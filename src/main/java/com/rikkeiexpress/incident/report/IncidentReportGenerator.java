package com.rikkeiexpress.incident.report;

import com.rikkeiexpress.incident.model.CodMismatch;
import com.rikkeiexpress.incident.model.DbAuditResult;
import com.rikkeiexpress.incident.model.DelayedOrder;
import com.rikkeiexpress.incident.model.Severity;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Sinh nội dung báo cáo Markdown tự động (CRITICAL_incident_audit.md hoặc
 * tương ứng theo mức độ) từ kết quả đối soát DB Audit + phân loại Severity.
 */
@Component
public class IncidentReportGenerator {

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(java.time.ZoneOffset.UTC);

    public String generateMarkdown(String incidentId,
                                    Instant generatedAt,
                                    Severity severity,
                                    DbAuditResult auditResult,
                                    int sqlInjectionBlocked,
                                    int pathTraversalBlocked,
                                    List<String> recommendedActions,
                                    String traceId) {

        StringBuilder sb = new StringBuilder();
        sb.append("# 🚨 Incident Audit Report — ").append(incidentId).append("\n\n");
        sb.append("| Field | Value |\n|---|---|\n");
        sb.append("| Severity | **").append(severity).append("** |\n");
        sb.append("| Generated At | ").append(TS_FORMAT.format(generatedAt)).append(" |\n");
        sb.append("| Delayed Orders | ").append(auditResult.delayedOrderCount()).append(" |\n");
        sb.append("| COD Mismatches | ").append(auditResult.codMismatches().size()).append(" |\n");
        sb.append("| Total Failed COD (VNĐ) | ")
                .append(String.format("%,d", auditResult.totalFailedCodAmountVnd().longValue()))
                .append(" |\n");
        sb.append("| SQLi Attempts Blocked | ").append(sqlInjectionBlocked).append(" |\n");
        sb.append("| Path Traversal Attempts Blocked | ").append(pathTraversalBlocked).append(" |\n");
        sb.append("| LLMOps Trace ID (Langfuse) | `").append(traceId).append("` |\n\n");

        sb.append("## 1. Tóm tắt sự cố\n\n");
        sb.append(String.format(
                "Hệ thống Autonomous Incident Responder phát hiện **%d đơn hàng trễ giao** và " +
                "**%d giao dịch COD lệch số liệu** (tổng giá trị lệch: **%,d VNĐ**) trong phiên quét log gần nhất. " +
                "Mức độ nghiêm trọng được Agent tự động phân loại là **%s** dựa trên ngưỡng cấu hình " +
                "(>5 đơn trễ HOẶC giá trị COD lỗi > 10.000.000 VNĐ).\n\n",
                auditResult.delayedOrderCount(),
                auditResult.codMismatches().size(),
                auditResult.totalFailedCodAmountVnd().longValue(),
                severity));

        sb.append("## 2. Chi tiết đơn hàng trễ giao\n\n");
        if (auditResult.delayedOrders().isEmpty()) {
            sb.append("_Không phát hiện đơn hàng trễ giao trong phiên này._\n\n");
        } else {
            sb.append("| Order ID | Hub | Độ trễ (phút) |\n|---|---|---|\n");
            for (DelayedOrder o : auditResult.delayedOrders()) {
                sb.append("| ").append(o.orderId()).append(" | ").append(o.hubCode())
                        .append(" | ").append(o.delayMinutes()).append(" |\n");
            }
            sb.append("\n");
        }

        sb.append("## 3. Chi tiết lệch COD\n\n");
        if (auditResult.codMismatches().isEmpty()) {
            sb.append("_Không phát hiện lệch COD trong phiên này._\n\n");
        } else {
            sb.append("| Order ID | COD Kỳ Vọng (VNĐ) | COD Đối Soát (VNĐ) | Chênh Lệch (VNĐ) |\n|---|---|---|---|\n");
            for (CodMismatch m : auditResult.codMismatches()) {
                sb.append("| ").append(m.orderId()).append(" | ")
                        .append(String.format("%,d", m.expectedAmountVnd().longValue())).append(" | ")
                        .append(String.format("%,d", m.reconciledAmountVnd().longValue())).append(" | ")
                        .append(String.format("%,d", m.deltaVnd().longValue())).append(" |\n");
            }
            sb.append("\n");
        }

        sb.append("## 4. Cảnh báo bảo mật dữ liệu (Data Sanitization)\n\n");
        sb.append("- Số dòng log nghi ngờ SQL Injection đã bị chặn: **").append(sqlInjectionBlocked).append("**\n");
        sb.append("- Số dòng log nghi ngờ Path Traversal đã bị chặn: **").append(pathTraversalBlocked).append("**\n\n");

        sb.append("## 5. Khuyến nghị hành động");
        if (severity == Severity.CRITICAL) {
            sb.append(" (⚠️ KHẨN CẤP)");
        }
        sb.append("\n\n");
        for (String action : recommendedActions) {
            sb.append("- [ ] ").append(action).append("\n");
        }
        sb.append("\n---\n");
        sb.append("_Báo cáo được sinh tự động bởi AutonomousLogisticsAgentService. ")
                .append("Trace chi tiết (tool latency, token usage, error status) có thể tra cứu trên Langfuse với Trace ID ở trên._\n");

        return sb.toString();
    }
}
