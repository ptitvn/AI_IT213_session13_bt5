package com.rikkeiexpress.incident.model;

/**
 * Mức độ nghiêm trọng của sự cố logistics, được Agent tự động phân loại
 * dựa trên số lượng đơn hàng trễ và giá trị COD lỗi phát hiện được.
 */
public enum Severity {
    LOW,
    MEDIUM,
    CRITICAL
}
