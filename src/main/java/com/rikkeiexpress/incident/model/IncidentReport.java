package com.rikkeiexpress.incident.model;

import java.time.Instant;
import java.util.List;

public record IncidentReport(
        String incidentId,
        Instant generatedAt,
        Severity severity,
        DbAuditResult auditResult,
        SanitizedIncidentLog sanitizedLog,
        List<String> recommendedActions,
        String archivedReportPath,
        String archivedRawLogGzPath,
        String traceId
) {
}
