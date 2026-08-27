package com.rikkeiexpress.incident.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * Kết quả của giai đoạn 3 (DB Audit): đối soát dữ liệu log với Postgres
 * thông qua Postgres MCP Server.
 */
public record DbAuditResult(
        List<DelayedOrder> delayedOrders,
        List<CodMismatch> codMismatches,
        BigDecimal totalFailedCodAmountVnd
) {
    public int delayedOrderCount() {
        return delayedOrders.size();
    }
}
