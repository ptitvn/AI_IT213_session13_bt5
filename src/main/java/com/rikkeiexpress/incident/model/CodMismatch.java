package com.rikkeiexpress.incident.model;

import java.math.BigDecimal;

public record CodMismatch(
        String orderId,
        BigDecimal expectedAmountVnd,
        BigDecimal reconciledAmountVnd,
        BigDecimal deltaVnd
) {
}
