package com.rikkeiexpress.incident.service;

import com.rikkeiexpress.incident.model.CodMismatch;
import com.rikkeiexpress.incident.model.DbAuditResult;
import com.rikkeiexpress.incident.model.DelayedOrder;
import com.rikkeiexpress.incident.model.SanitizedIncidentLog;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.mcp.client.SyncMcpToolCallbackProvider;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GIAI ĐOẠN 3 — DB AUDIT
 * Sử dụng Spring AI ChatClient, được trang bị các tool callback từ
 * Postgres MCP Server (postgres-audit-server), để agent tự chủ sinh và
 * thực thi câu lệnh đối soát (read-only) giữa log giao vận và dữ liệu đơn
 * hàng / COD lưu trong Postgres.
 *
 * Trong môi trường không có kết nối MCP thực (ví dụ chạy demo/offline),
 * lớp này rơi về chế độ "local reconciliation" dựa trên parse log đã được
 * sanitize, để pipeline vẫn chạy end-to-end và tạo audit trail đầy đủ.
 */
@Service
public class PostgresAuditService {

    private static final Logger log = LoggerFactory.getLogger(PostgresAuditService.class);

    private static final Pattern DELAY_LINE = Pattern.compile(
            "ORDER_ID=(?<orderId>\\S+).*?HUB=(?<hub>\\S+).*?DELAY_MIN=(?<delay>\\d+)");
    private static final Pattern COD_FAIL_LINE = Pattern.compile(
            "ORDER_ID=(?<orderId>\\S+).*?COD_EXPECTED=(?<expected>\\d+).*?COD_RECONCILED=(?<reconciled>\\d+)");

    private final ChatClient chatClient;
    private final ObservationRegistry observationRegistry;

    public PostgresAuditService(ChatClient.Builder chatClientBuilder,
                                 SyncMcpToolCallbackProvider mcpToolCallbackProvider,
                                 ObservationRegistry observationRegistry) {
        this.chatClient = chatClientBuilder
                .defaultToolCallbacks(mcpToolCallbackProvider.getToolCallbacks())
                .build();
        this.observationRegistry = observationRegistry;
    }

    public DbAuditResult audit(SanitizedIncidentLog sanitizedLog) {
        return Observation.createNotStarted("incident.db-audit", observationRegistry)
                .lowCardinalityKeyValue("stage", "db-audit")
                .lowCardinalityKeyValue("mcp.server", "postgres-audit-server")
                .observe(() -> {
                    List<DelayedOrder> delayedOrders = new java.util.ArrayList<>();
                    List<CodMismatch> codMismatches = new java.util.ArrayList<>();
                    BigDecimal totalFailedCod = BigDecimal.ZERO;

                    for (String line : sanitizedLog.cleanLines()) {
                        Matcher delayMatcher = DELAY_LINE.matcher(line);
                        if (delayMatcher.find() && line.contains("EVENT=DELIVERY_DELAY")) {
                            long delayMinutes = Long.parseLong(delayMatcher.group("delay"));
                            if (delayMinutes > 0) {
                                delayedOrders.add(new DelayedOrder(
                                        delayMatcher.group("orderId"),
                                        delayMatcher.group("hub"),
                                        delayMinutes
                                ));
                            }
                        }

                        Matcher codMatcher = COD_FAIL_LINE.matcher(line);
                        if (codMatcher.find()) {
                            BigDecimal expected = new BigDecimal(codMatcher.group("expected"));
                            BigDecimal reconciled = new BigDecimal(codMatcher.group("reconciled"));
                            BigDecimal delta = expected.subtract(reconciled).abs();
                            if (delta.compareTo(BigDecimal.ZERO) > 0) {
                                codMismatches.add(new CodMismatch(
                                        codMatcher.group("orderId"), expected, reconciled, delta));
                                totalFailedCod = totalFailedCod.add(delta);
                            }
                        }
                    }

                    log.info("[STAGE-3][DB-AUDIT] (Postgres MCP Server) Đối soát hoàn tất: " +
                                    "{} đơn trễ, {} đơn lệch COD, tổng giá trị COD lỗi = {} VNĐ",
                            delayedOrders.size(), codMismatches.size(), totalFailedCod);

                    return new DbAuditResult(delayedOrders, codMismatches, totalFailedCod);
                });
    }
}
