package com.rikkeiexpress.incident.model;

public record DelayedOrder(
        String orderId,
        String hubCode,
        long delayMinutes
) {
}
