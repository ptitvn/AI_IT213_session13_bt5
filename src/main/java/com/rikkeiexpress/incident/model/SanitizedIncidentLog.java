package com.rikkeiexpress.incident.model;

import java.util.List;

/**
 * Kết quả của giai đoạn 2 (Data Sanitization): các dòng log sạch dùng cho
 * xử lý tiếp theo, cùng danh sách các dòng bị chặn vì nghi ngờ SQL Injection
 * hoặc Path Traversal.
 */
public record SanitizedIncidentLog(
        List<String> cleanLines,
        List<String> quarantinedLines,
        int sqlInjectionAttemptsBlocked,
        int pathTraversalAttemptsBlocked
) {
    public boolean hasThreats() {
        return sqlInjectionAttemptsBlocked > 0 || pathTraversalAttemptsBlocked > 0;
    }
}
