package com.chickennw.utils.database.audit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

public class AuditHistory {

    private static final Comparator<Map<String, Object>> NEWEST_FIRST =
            Comparator.comparing((Map<String, Object> row) -> (Long) row.get("createdAt")).reversed();

    private final AuditLog auditLog;
    private final List<String> actions;
    private final Set<String> targetedActions;

    public AuditHistory(AuditLog auditLog, List<String> actions, Set<String> targetedActions) {
        this.auditLog = auditLog;
        this.actions = List.copyOf(actions);
        this.targetedActions = Set.copyOf(targetedActions);
    }

    public CompletableFuture<List<Map<String, Object>>> query(UUID playerUuid, long from, long to, int limit, Collection<String> kinds) {
        List<String> selected = actions.stream().filter(action -> kinds == null || kinds.isEmpty() || kinds.contains(action)).toList();

        return auditLog.flushNow().thenCompose(ignored -> {
            List<CompletableFuture<List<Map<String, Object>>>> queries = new ArrayList<>();
            for (String action : selected) {
                queries.add(rows(action, false, playerUuid, from, to, limit));
                if (targetedActions.contains(action)) queries.add(rows(action, true, playerUuid, from, to, limit));
            }

            return join(queries).thenApply(rows -> rows.flatMap(List::stream).sorted(NEWEST_FIRST).limit(limit).toList());
        });
    }

    public CompletableFuture<List<String>> unreadableTargets() {
        return join(targetedActions.stream().map(action -> auditLog.isTargetIndexed(action).thenApply(indexed -> indexed ? null : action)).toList())
                .thenApply(values -> values.filter(Objects::nonNull).sorted().toList());
    }

    public CompletableFuture<Long> oldest() {
        return join(actions.stream().map(auditLog::oldest).toList())
                .thenApply(values -> values.filter(Objects::nonNull).min(Long::compare).orElse(null));
    }

    public int retentionDays() {
        return auditLog.retentionDays();
    }

    private CompletableFuture<List<Map<String, Object>>> rows(String action, boolean target, UUID playerUuid, long from, long to, int limit) {
        return auditLog.history(action, target, playerUuid, from, to, limit)
                .thenApply(records -> records.stream().map(record -> record.toMap(action)).toList());
    }

    private static <T> CompletableFuture<Stream<T>> join(List<CompletableFuture<T>> futures) {
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> futures.stream().map(CompletableFuture::join));
    }
}
