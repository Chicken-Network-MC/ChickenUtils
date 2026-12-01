package com.chickennw.utils.database.audit;

import java.time.Duration;

public record AuditSettings(Duration flushInterval, int batchSize, int retentionDays) {

    public static AuditSettings defaults() {
        return new AuditSettings(Duration.ofMinutes(10), 100, 30);
    }
}
