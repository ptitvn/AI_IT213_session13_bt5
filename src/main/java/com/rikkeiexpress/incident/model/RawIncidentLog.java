package com.rikkeiexpress.incident.model;

import java.time.Instant;
import java.util.List;

/**
 * Kết quả của giai đoạn 1 (Incident Ingestion): log thô đọc được từ nguồn
 * (file log hệ thống vận đơn / webhook COD) trước khi được sanitize.
 */
public record RawIncidentLog(
        String sourceId,
        Instant ingestedAt,
        List<String> rawLines
) {
}
