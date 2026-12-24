package com.chickennw.utils.database.audit;

import com.chickennw.utils.database.sql.Database;
import com.chickennw.utils.logger.LoggerFactory;
import org.hibernate.Session;
import org.hibernate.jdbc.Work;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class AuditLog {

    private static final Pattern NAME = Pattern.compile("[a-z0-9_]{1,24}");
    private static final int MAX_QUEUE_SIZE = 50_000;
    private static final int READ_TIMEOUT_SECONDS = 6;
    private static final int INDEX_LOCK_WAIT_SECONDS = 5;
    private static final Set<Integer> TABLE_BEING_CREATED = Set.of(1146, 1061);
    private static final String COLUMNS = "created_at BIGINT NOT NULL, server VARCHAR(64), player_uuid VARCHAR(36), "
            + "player_name VARCHAR(32), target_uuid VARCHAR(36), target_name VARCHAR(64), subject VARCHAR(128), "
            + "amount DOUBLE, world VARCHAR(64), x DOUBLE, y DOUBLE, z DOUBLE, details ";
    private static final String INSERT = "INSERT INTO %s (created_at, server, player_uuid, player_name, target_uuid, "
            + "target_name, subject, amount, world, x, y, z, details) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final Logger logger = LoggerFactory.getLogger();
    private final LinkedBlockingQueue<AuditEntry> queue = new LinkedBlockingQueue<>(MAX_QUEUE_SIZE);
    private final Map<String, String> tables = new ConcurrentHashMap<>();
    private final Set<String> createdTables = ConcurrentHashMap.newKeySet();
    private final Set<String> targetTables = ConcurrentHashMap.newKeySet();
    private final Set<String> targetIndexes = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean flushQueued = new AtomicBoolean();
    private final AtomicInteger dropped = new AtomicInteger();
    private final Database database;
    private final String plugin;
    private final String server;
    private final AuditSettings settings;
    private final ScheduledThreadPoolExecutor scheduler;

    public AuditLog(Database database, String plugin, String server) {
        this(database, plugin, server, AuditSettings.defaults());
    }

    public AuditLog(Database database, String plugin, String server, AuditSettings settings) {
        this.database = database;
        this.plugin = validate(plugin);
        this.server = AuditEntry.truncate(server == null || server.isBlank() ? System.getenv().getOrDefault("HOSTNAME", "unknown") : server, 64);
        this.settings = settings;

        scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, plugin + "-audit-log");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.DiscardPolicy());

        long interval = settings.flushInterval().toMillis();
        scheduler.scheduleWithFixedDelay(this::flush, interval, interval, TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(this::purge, 1, 1, TimeUnit.DAYS);
    }

    public void register(String... actions) {
        register(Set.of(), actions);
    }

    public void register(Set<String> targetedActions, String... actions) {
        List<String> tableNames = Arrays.stream(actions).map(this::table).toList();
        List<String> targetNames = targetedActions.stream().map(this::table).toList();
        targetTables.addAll(targetNames);
        scheduler.execute(() -> {
            try {
                work(connection -> {
                    for (String table : tableNames) createTable(connection, table);
                });
            } catch (Exception exception) {
                logger.warn("Failed to create audit log tables {}", tableNames, exception);
            }
        });
        if (!targetNames.isEmpty() && database.getDatabaseType().equalsIgnoreCase("mysql"))
            Thread.ofPlatform().daemon().name(plugin + "-audit-index").start(() -> indexTargets(targetNames));
    }

    public AuditEntry log(String action) {
        return new AuditEntry(this, table(action));
    }

    public CompletableFuture<List<AuditRecord>> query(String action, int limit, int offset) {
        return query(action, null, null, limit, offset);
    }

    public CompletableFuture<List<AuditRecord>> query(String action, UUID playerUuid, int limit, int offset) {
        return query(action, "player_uuid", playerUuid.toString(), limit, offset);
    }

    public CompletableFuture<List<AuditRecord>> query(String action, String playerName, int limit, int offset) {
        return query(action, "player_name", playerName, limit, offset);
    }

    CompletableFuture<List<AuditRecord>> history(String action, boolean target, UUID playerUuid, long from, long to, int limit) {
        String table = table(action);
        String party = target ? "target_uuid = ? AND (player_uuid IS NULL OR player_uuid <> ?)" : "player_uuid = ?";
        String sql = "SELECT * FROM " + table + " WHERE " + party + " AND created_at BETWEEN ? AND ? ORDER BY created_at DESC, id DESC LIMIT ?";
        return readHistory((connection, timeout) -> {
            if (target && !hasTargetIndex(connection, table)) return List.of();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = 1;
                statement.setString(index++, playerUuid.toString());
                if (target) statement.setString(index++, playerUuid.toString());
                statement.setLong(index++, from);
                statement.setLong(index++, to);
                statement.setInt(index, limit);
                statement.setQueryTimeout(timeout);
                return records(statement);
            }
        });
    }

    CompletableFuture<Boolean> isTargetIndexed(String action) {
        String table = table(action);
        return readHistory((connection, timeout) -> hasTargetIndex(connection, table));
    }

    CompletableFuture<Long> oldest(String action) {
        String table = table(action);
        return readHistory((connection, timeout) -> {
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(timeout);
                try (ResultSet resultSet = statement.executeQuery("SELECT MIN(created_at) FROM " + table)) {
                    resultSet.next();
                    long oldest = resultSet.getLong(1);
                    return resultSet.wasNull() ? null : oldest;
                }
            }
        });
    }

    CompletableFuture<Void> flushNow() {
        return CompletableFuture.runAsync(this::flush, database.getHistoryExecutor());
    }

    int retentionDays() {
        return settings.retentionDays();
    }

    public void close() {
        scheduler.shutdown();
        try {
            scheduler.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        flush();
    }

    void enqueue(AuditEntry entry) {
        offer(entry);
        if (queue.size() >= settings.batchSize() && flushQueued.compareAndSet(false, true)) scheduler.execute(this::flush);
    }

    private void offer(AuditEntry entry) {
        while (!queue.offer(entry)) {
            queue.poll();
            dropped.incrementAndGet();
        }
    }

    private void flush() {
        flushQueued.set(false);
        int droppedCount = dropped.getAndSet(0);
        if (droppedCount > 0) logger.warn("Audit log queue of {} was full, dropped {} oldest entries", plugin, droppedCount);

        List<AuditEntry> entries = new ArrayList<>();
        queue.drainTo(entries);
        if (entries.isEmpty()) return;

        try {
            work(connection -> insert(connection, entries));
        } catch (Exception exception) {
            List<AuditEntry> retries = entries.stream().filter(AuditEntry::retry).toList();
            retries.forEach(this::offer);
            logger.warn("Failed to write {} audit log entries of {}, requeued {}", entries.size(), plugin, retries.size(), exception);
        }
    }

    private void insert(Connection connection, List<AuditEntry> entries) throws SQLException {
        Map<String, List<AuditEntry>> entriesByTable = entries.stream().collect(Collectors.groupingBy(AuditEntry::table));
        for (String table : entriesByTable.keySet()) createTable(connection, table);

        connection.setAutoCommit(false);
        try {
            for (Map.Entry<String, List<AuditEntry>> group : entriesByTable.entrySet()) {
                try (PreparedStatement statement = connection.prepareStatement(INSERT.formatted(group.getKey()))) {
                    for (AuditEntry entry : group.getValue()) {
                        entry.bind(statement, server);
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
            }
            connection.commit();
        } catch (Exception exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    private CompletableFuture<List<AuditRecord>> query(String action, String column, String value, int limit, int offset) {
        String table = table(action);
        String filter = column == null ? "" : " WHERE " + column + " = ?";
        String sql = "SELECT * FROM " + table + filter + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?";

        return CompletableFuture.supplyAsync(() -> {
            try (Session session = database.getSessionFactory().openSession()) {
                return session.doReturningWork(connection -> {
                    createTable(connection, table);
                    try (PreparedStatement statement = connection.prepareStatement(sql)) {
                        int index = 1;
                        if (column != null) statement.setString(index++, value);
                        statement.setInt(index++, limit);
                        statement.setInt(index, offset);

                        List<AuditRecord> records = new ArrayList<>();
                        try (ResultSet resultSet = statement.executeQuery()) {
                            while (resultSet.next()) records.add(AuditRecord.of(resultSet));
                        }
                        return records;
                    }
                });
            }
        }, database.getExecutor());
    }

    private <T> CompletableFuture<T> readHistory(HistoryWork<T> work) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(READ_TIMEOUT_SECONDS);
        return CompletableFuture.supplyAsync(() -> {
            int timeout = (int) TimeUnit.NANOSECONDS.toSeconds(deadline - System.nanoTime());
            if (timeout <= 0) throw new IllegalStateException("Audit log read of " + plugin + " timed out");

            try (Session session = database.getSessionFactory().openSession()) {
                return session.doReturningWork(connection -> work.execute(connection, timeout));
            }
        }, database.getHistoryExecutor());
    }

    private static List<AuditRecord> records(PreparedStatement statement) throws SQLException {
        List<AuditRecord> records = new ArrayList<>();
        try (ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) records.add(AuditRecord.of(resultSet));
        }
        return records;
    }

    private boolean hasTargetIndex(Connection connection, String table) throws SQLException {
        if (targetIndexes.contains(table)) return true;

        DatabaseMetaData metadata = connection.getMetaData();
        String name = metadata.storesUpperCaseIdentifiers() ? table.toUpperCase(Locale.ROOT) : table;
        try (ResultSet columns = metadata.getIndexInfo(connection.getCatalog(), null, name, false, true)) {
            while (columns.next())
                if (columns.getInt("ORDINAL_POSITION") == 1 && "target_uuid".equalsIgnoreCase(columns.getString("COLUMN_NAME")))
                    targetIndexes.add(table);
        }
        return targetIndexes.contains(table);
    }

    private void indexTargets(List<String> tableNames) {
        try {
            work(connection -> {
                for (String table : tableNames) {
                    try {
                        indexTarget(connection, table);
                    } catch (SQLException exception) {
                        if (TABLE_BEING_CREATED.contains(exception.getErrorCode())) continue;
                        logger.warn("Failed to index {}, will retry on next startup: {}", table, exception.getMessage());
                    }
                }
            });
        } catch (Exception exception) {
            logger.warn("Failed to index audit logs of {}, will retry on next startup: {}", plugin, exception.getMessage());
        }
    }

    private void indexTarget(Connection connection, String table) throws SQLException {
        String lock = "(MD5(CONCAT(DATABASE(), '.%s'))".formatted(table);
        try (Statement statement = connection.createStatement()) {
            try (ResultSet resultSet = statement.executeQuery("SELECT GET_LOCK" + lock + ", 0)")) {
                if (!resultSet.next() || resultSet.getInt(1) != 1) return;
            }

            try {
                if (hasTargetIndex(connection, table)) return;

                long startedAt = System.currentTimeMillis();
                statement.execute("SET SESSION lock_wait_timeout = " + INDEX_LOCK_WAIT_SECONDS);
                statement.execute("ALTER TABLE " + table + " ADD INDEX idx_target_uuid (target_uuid, created_at), ALGORITHM=INPLACE, LOCK=NONE");
                logger.info("Indexed {} in {} ms", table, System.currentTimeMillis() - startedAt);
            } finally {
                statement.execute("SET SESSION lock_wait_timeout = DEFAULT");
                statement.execute("DO RELEASE_LOCK" + lock + ")");
            }
        }
    }

    private void createTable(Connection connection, String table) throws SQLException {
        if (createdTables.contains(table)) return;

        try (Statement statement = connection.createStatement()) {
            for (String sql : ddl(table)) statement.execute(sql);
        }
        createdTables.add(table);
        purge(connection, table);
    }

    private List<String> ddl(String table) {
        return switch (database.getDatabaseType().toLowerCase(Locale.ROOT)) {
            case "mysql" -> List.of(("CREATE TABLE IF NOT EXISTS %s (id BIGINT AUTO_INCREMENT PRIMARY KEY, %s, "
                    + "INDEX idx_created (created_at), INDEX idx_player_uuid (player_uuid, created_at), "
                    + "INDEX idx_player_name (player_name, created_at)%s) DEFAULT CHARSET=utf8mb4").formatted(table, COLUMNS + "TEXT",
                    targetTables.contains(table) ? ", INDEX idx_target_uuid (target_uuid, created_at)" : ""));
            case "sqlite" -> withIndexes(table, "id INTEGER PRIMARY KEY, " + COLUMNS + "TEXT");
            default -> withIndexes(table, "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, " + COLUMNS + "LONGVARCHAR");
        };
    }

    private List<String> withIndexes(String table, String columns) {
        List<String> statements = new ArrayList<>(List.of(
                "CREATE TABLE IF NOT EXISTS %s (%s)".formatted(table, columns),
                "CREATE INDEX IF NOT EXISTS %s_created ON %s (created_at)".formatted(table, table),
                "CREATE INDEX IF NOT EXISTS %s_player_uuid ON %s (player_uuid, created_at)".formatted(table, table),
                "CREATE INDEX IF NOT EXISTS %s_player_name ON %s (player_name, created_at)".formatted(table, table)));
        if (targetTables.contains(table))
            statements.add("CREATE INDEX IF NOT EXISTS %s_target_uuid ON %s (target_uuid, created_at)".formatted(table, table));
        return statements;
    }

    private void purge() {
        try {
            work(connection -> createdTables.forEach(table -> purge(connection, table)));
        } catch (Exception exception) {
            logger.warn("Failed to purge audit logs of {}", plugin, exception);
        }
    }

    private void purge(Connection connection, String table) {
        if (settings.retentionDays() <= 0) return;

        long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(settings.retentionDays());
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + table + " WHERE created_at < ?")) {
            statement.setLong(1, cutoff);
            int deleted = statement.executeUpdate();
            if (deleted > 0) logger.info("Purged {} audit log rows older than {} days from {}", deleted, settings.retentionDays(), table);
        } catch (SQLException exception) {
            logger.warn("Failed to purge {}", table, exception);
        }
    }

    private void work(Work work) {
        try (Session session = database.getSessionFactory().openSession()) {
            session.doWork(work);
        }
    }

    private String table(String action) {
        return tables.computeIfAbsent(action, key -> "logs_" + plugin + "_" + validate(key));
    }

    private static String validate(String name) {
        if (name == null || !NAME.matcher(name).matches()) throw new IllegalArgumentException("Invalid audit log name: " + name);
        return name;
    }

    private interface HistoryWork<T> {

        T execute(Connection connection, int timeoutSeconds) throws SQLException;
    }
}
