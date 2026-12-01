package com.chickennw.utils.database.audit;

import com.google.gson.JsonObject;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.UUID;

public class AuditEntry {

    private static final int MAX_ATTEMPTS = 3;

    private final AuditLog auditLog;
    private final String table;
    private final long createdAt = System.currentTimeMillis();
    private final JsonObject details = new JsonObject();
    private UUID playerUuid;
    private String playerName;
    private UUID targetUuid;
    private String targetName;
    private String subject;
    private Double amount;
    private String world;
    private Double x;
    private Double y;
    private Double z;
    private int attempts;

    AuditEntry(AuditLog auditLog, String table) {
        this.auditLog = auditLog;
        this.table = table;
    }

    public AuditEntry player(OfflinePlayer player) {
        return player(player.getUniqueId(), player.getName());
    }

    public AuditEntry player(UUID uuid, String name) {
        playerUuid = uuid;
        playerName = name;
        return this;
    }

    public AuditEntry target(OfflinePlayer target) {
        return target(target.getUniqueId(), target.getName());
    }

    public AuditEntry target(UUID uuid, String name) {
        targetUuid = uuid;
        targetName = name;
        return this;
    }

    public AuditEntry subject(String subject) {
        this.subject = subject;
        return this;
    }

    public AuditEntry amount(double amount) {
        this.amount = amount;
        return this;
    }

    public AuditEntry location(Location location) {
        return location(location.isWorldLoaded() ? location.getWorld().getName() : null, location.getX(), location.getY(), location.getZ());
    }

    public AuditEntry location(String world, double x, double y, double z) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        return this;
    }

    public AuditEntry detail(String key, String value) {
        details.addProperty(key, value);
        return this;
    }

    public AuditEntry detail(String key, Number value) {
        details.addProperty(key, value);
        return this;
    }

    public AuditEntry detail(String key, Boolean value) {
        details.addProperty(key, value);
        return this;
    }

    public void write() {
        auditLog.enqueue(this);
    }

    String table() {
        return table;
    }

    boolean retry() {
        return ++attempts < MAX_ATTEMPTS;
    }

    void bind(PreparedStatement statement, String server) throws SQLException {
        statement.setLong(1, createdAt);
        statement.setObject(2, server, Types.VARCHAR);
        statement.setObject(3, playerUuid == null ? null : playerUuid.toString(), Types.VARCHAR);
        statement.setObject(4, truncate(playerName, 32), Types.VARCHAR);
        statement.setObject(5, targetUuid == null ? null : targetUuid.toString(), Types.VARCHAR);
        statement.setObject(6, truncate(targetName, 64), Types.VARCHAR);
        statement.setObject(7, truncate(subject, 128), Types.VARCHAR);
        statement.setObject(8, amount, Types.DOUBLE);
        statement.setObject(9, truncate(world, 64), Types.VARCHAR);
        statement.setObject(10, x, Types.DOUBLE);
        statement.setObject(11, y, Types.DOUBLE);
        statement.setObject(12, z, Types.DOUBLE);
        statement.setObject(13, details.isEmpty() ? null : details.toString(), Types.VARCHAR);
    }

    static String truncate(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }
}
