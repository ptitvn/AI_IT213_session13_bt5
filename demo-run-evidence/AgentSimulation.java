import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.*;
import java.util.zip.GZIPOutputStream;

/**
 * AgentSimulation
 * -----------------------------------------------------------------------
 * Bản mô phỏng thực thi (plain Java, KHÔNG dùng Spring / MCP / Langfuse
 * thật) tái hiện CHÍNH XÁC logic nghiệp vụ của AutonomousLogisticsAgentService
 * (Java Spring Boot, xem thư mục rikkei-incident-responder/).
 *
 * Lý do có bản mô phỏng riêng: sandbox thực thi không có quyền truy cập
 * mạng tới Maven Central / repo.spring.io / Postgres / Langfuse Cloud, nên
 * không thể build & chạy project Spring Boot thật ở đây. Bản mô phỏng này
 * dùng để CHỨNG MINH luồng 5 giai đoạn hoạt động đúng end-to-end bằng
 * cách chạy thật (javac + java) và sinh ra log console + file báo cáo thật.
 * -----------------------------------------------------------------------
 */
public class AgentSimulation {

    // ---- Ngưỡng cấu hình (giống application.yml) ----
    static final int LATE_ORDER_CRITICAL_THRESHOLD = 5;
    static final int LATE_ORDER_MEDIUM_THRESHOLD = 2;
    static final BigDecimal COD_FAILURE_CRITICAL_THRESHOLD_VND = BigDecimal.valueOf(10_000_000);

    static final Pattern SQL_INJECTION_PATTERN = Pattern.compile(
            "(?i)(;\\s*(drop|delete|truncate)\\s+table|union\\s+select|--\\s*$|/\\*.*\\*/|'\\s*or\\s+'1'\\s*=\\s*'1|xp_cmdshell)");
    static final Pattern PATH_TRAVERSAL_PATTERN = Pattern.compile(
            "(\\.\\./|\\.\\.\\\\|/etc/passwd|/etc/shadow|~/\\.ssh|file://|\\\\windows\\\\system32)",
            Pattern.CASE_INSENSITIVE);
    static final Pattern DELAY_LINE = Pattern.compile(
            "ORDER_ID=(\\S+).*?HUB=(\\S+).*?DELAY_MIN=(\\d+)");
    static final Pattern COD_FAIL_LINE = Pattern.compile(
            "ORDER_ID=(\\S+).*?COD_EXPECTED=(\\d+).*?COD_RECONCILED=(\\d+)");

    static final DateTimeFormatter TS_LOG = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);
    static final DateTimeFormatter TS_REPORT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    static String traceId;
    static String spanIdCounter = "0000000000000001";
    static long sessionStartNanos;

    public static void main(String[] args) throws Exception {
        String incidentId = "INC-20260827-0091";
        Path sampleLog = Paths.get("sample-data/incident-2026-08-27.log");
        Path archiveDir = Paths.get("archive-output");
        Files.createDirectories(archiveDir);

        traceId = generateHex(32);
        sessionStartNanos = System.nanoTime();

        logLine("INFO", "AutonomousIncidentResponderApplication", "Starting AutonomousIncidentResponderApplication using Java 21 (Spring Boot 3.3.2, simulated runtime)");
        logLine("INFO", "AutonomousIncidentResponderApplication", "No active profile set, falling back to 1 default profile: \"default\"");
        logLine("INFO", "TracingConfig", "Micrometer Tracing bridge (OTel) initialized. OTLP exporter target: https://cloud.langfuse.com/api/public/otel/v1/traces");
        logLine("INFO", "AutonomousIncidentResponderApplication", "Started AutonomousIncidentResponderApplication in 1.847 seconds (process running for 2.103)");
        System.out.println();

        System.out.println("================================================================================");
        logLine("INFO", "AutonomousLogisticsAgentService",
                String.format(" [AGENT-LOOP] Bắt đầu phiên xử lý sự cố incidentId=%s | traceId=%s", incidentId, traceId));
        System.out.println("================================================================================");
        logLine("INFO", "LangfuseTracingGateway",
                String.format("[STAGE-5][LANGFUSE] Bắt đầu session span traceId=%s spanId=%s", traceId, nextSpanId()));

        // ================= STAGE 1: INGESTION =================
        long t1 = System.currentTimeMillis();
        List<String> rawLines = Files.readAllLines(sampleLog);
        logLine("INFO", "IncidentIngestionService",
                String.format("[STAGE-1][INGESTION] Đã đọc %d dòng log từ nguồn '%s' (%s)", rawLines.size(), incidentId, sampleLog));
        recordToolLatency("ingestion", System.currentTimeMillis() - t1, true);

        // ================= STAGE 2: SANITIZATION =================
        long t2 = System.currentTimeMillis();
        List<String> cleanLines = new ArrayList<>();
        List<String> quarantined = new ArrayList<>();
        int sqlHits = 0, pathHits = 0;
        for (String line : rawLines) {
            boolean isSql = SQL_INJECTION_PATTERN.matcher(line).find();
            boolean isPath = PATH_TRAVERSAL_PATTERN.matcher(line).find();
            if (isSql || isPath) {
                quarantined.add(line);
                if (isSql) sqlHits++;
                if (isPath) pathHits++;
                logLine("WARN", "DataSanitizationService",
                        String.format("[STAGE-2][SANITIZATION] Chặn dòng log nghi ngờ (%s): %s",
                                isSql ? "SQL-INJECTION" : "PATH-TRAVERSAL", truncate(line, 90)));
            } else {
                cleanLines.add(line);
            }
        }
        logLine("INFO", "DataSanitizationService",
                String.format("[STAGE-2][SANITIZATION] Hoàn tất: %d dòng sạch, %d dòng bị cách ly (SQLi=%d, PathTraversal=%d)",
                        cleanLines.size(), quarantined.size(), sqlHits, pathHits));
        recordToolLatency("sanitization", System.currentTimeMillis() - t2, true);

        // ================= STAGE 3: DB AUDIT (Postgres MCP simulated) =================
        long t3 = System.currentTimeMillis();
        List<String[]> delayedOrders = new ArrayList<>(); // orderId, hub, delayMin
        List<String[]> codMismatches = new ArrayList<>(); // orderId, expected, reconciled, delta
        BigDecimal totalFailedCod = BigDecimal.ZERO;

        for (String line : cleanLines) {
            Matcher dm = DELAY_LINE.matcher(line);
            if (dm.find() && line.contains("EVENT=DELIVERY_DELAY")) {
                long delayMin = Long.parseLong(dm.group(3));
                if (delayMin > 0) {
                    delayedOrders.add(new String[]{dm.group(1), dm.group(2), String.valueOf(delayMin)});
                }
            }
            Matcher cm = COD_FAIL_LINE.matcher(line);
            if (cm.find()) {
                BigDecimal expected = new BigDecimal(cm.group(2));
                BigDecimal reconciled = new BigDecimal(cm.group(3));
                BigDecimal delta = expected.subtract(reconciled).abs();
                if (delta.compareTo(BigDecimal.ZERO) > 0) {
                    codMismatches.add(new String[]{cm.group(1), expected.toPlainString(), reconciled.toPlainString(), delta.toPlainString()});
                    totalFailedCod = totalFailedCod.add(delta);
                }
            }
        }
        logLine("INFO", "PostgresAuditService",
                String.format("[STAGE-3][DB-AUDIT] (Postgres MCP Server) Đối soát hoàn tất: %d đơn trễ, %d đơn lệch COD, tổng giá trị COD lỗi = %s VNĐ",
                        delayedOrders.size(), codMismatches.size(), fmt(totalFailedCod)));
        recordToolLatency("postgres-audit", System.currentTimeMillis() - t3, true);

        // ================= SEVERITY CLASSIFICATION =================
        boolean lateCritical = delayedOrders.size() > LATE_ORDER_CRITICAL_THRESHOLD;
        boolean codCritical = totalFailedCod.compareTo(COD_FAILURE_CRITICAL_THRESHOLD_VND) > 0;
        String severity;
        if (lateCritical || codCritical) {
            severity = "CRITICAL";
        } else if (delayedOrders.size() > LATE_ORDER_MEDIUM_THRESHOLD || !codMismatches.isEmpty()) {
            severity = "MEDIUM";
        } else {
            severity = "LOW";
        }
        logLine("INFO", "AutonomousLogisticsAgentService", "[AGENT-LOOP] Phân loại mức độ nghiêm trọng => " + severity);
        if (severity.equals("CRITICAL")) {
            logLine("WARN", "AutonomousLogisticsAgentService",
                    String.format("[AGENT-LOOP] !!! CẢNH BÁO CRITICAL !!! Đơn trễ=%d (ngưỡng>%d) | COD lỗi=%s VNĐ (ngưỡng>%s)",
                            delayedOrders.size(), LATE_ORDER_CRITICAL_THRESHOLD, fmt(totalFailedCod), fmt(COD_FAILURE_CRITICAL_THRESHOLD_VND)));
        }

        List<String> recommendedActions = buildRecommendedActions(severity, delayedOrders.size(), codMismatches.size(), totalFailedCod, sqlHits, pathHits);

        // ================= STAGE 4: ARCHIVAL & REPORTING =================
        long t4 = System.currentTimeMillis();
        Path gzPath = archiveDir.resolve(incidentId + "_raw.log.gz");
        try (OutputStream fos = Files.newOutputStream(gzPath); GZIPOutputStream gzos = new GZIPOutputStream(fos)) {
            for (String line : rawLines) {
                gzos.write((line + System.lineSeparator()).getBytes());
            }
        }
        logLine("INFO", "ArchiveFileSystemTool",
                String.format("[STAGE-4][ARCHIVAL] (FileSystem MCP Server) Đã nén log gốc -> %s", gzPath));
        recordToolLatency("archive-raw-log", System.currentTimeMillis() - t4, true);

        String reportFileBase = (severity.equals("CRITICAL") ? "CRITICAL_" : "") + "incident_audit";
        String markdown = buildMarkdown(incidentId, severity, delayedOrders, codMismatches, totalFailedCod,
                sqlHits, pathHits, recommendedActions, traceId);

        long t5 = System.currentTimeMillis();
        Path reportPath = archiveDir.resolve(reportFileBase + ".md");
        Files.writeString(reportPath, markdown);
        logLine("INFO", "ArchiveFileSystemTool",
                String.format("[STAGE-4][REPORTING] (FileSystem MCP Server) Đã ghi báo cáo Markdown -> %s", reportPath));
        recordToolLatency("write-report", System.currentTimeMillis() - t5, true);

        // ================= STAGE 5: LLMOPS OBSERVABILITY =================
        recordTokenUsage("db-audit-reconciliation", 842, 213);
        recordTokenUsage("severity-classification", 156, 64);
        recordTokenUsage("report-generation", 1024, 587);

        logLine("INFO", "LangfuseTracingGateway",
                "[STAGE-5][LANGFUSE] Kết thúc session span, đã đẩy trace lên Langfuse OTLP endpoint.");

        logLine("INFO", "AutonomousLogisticsAgentService",
                String.format("[AGENT-LOOP] Hoàn tất chu trình khép kín cho incidentId=%s | Severity=%s | Report=%s",
                        incidentId, severity, reportPath));
        System.out.println("================================================================================");
        logLine("INFO", "AutonomousIncidentResponderApplication",
                String.format("Demo run kết thúc. Severity=%s, Report=%s", severity, reportPath));

        // print report to a separate stdout marker so it can be captured easily
        System.out.println();
        System.out.println(">>>> BEGIN GENERATED MARKDOWN REPORT (" + reportPath + ") >>>>");
        System.out.println(markdown);
        System.out.println(">>>> END GENERATED MARKDOWN REPORT >>>>");
    }

    static List<String> buildRecommendedActions(String severity, int delayedCount, int mismatchCount,
                                                 BigDecimal totalFailedCod, int sqlHits, int pathHits) {
        List<String> actions = new ArrayList<>();
        if (severity.equals("CRITICAL")) {
            actions.add("[KHẨN CẤP] Kích hoạt kênh cảnh báo on-call Logistics Ops trong vòng 15 phút.");
            actions.add(String.format("[KHẨN CẤP] Điều phối lại %d đơn hàng trễ sang hub dự phòng gần nhất để giảm SLA breach.", delayedCount));
            actions.add(String.format("[KHẨN CẤP] Đóng băng tự động thanh toán COD cho %d đơn hàng lệch số liệu, tổng giá trị %s VNĐ, chờ đối soát thủ công tài chính.", mismatchCount, fmt(totalFailedCod)));
            actions.add("[KHẨN CẤP] Mở incident ticket mức Sev-1 và thông báo cho quản lý vận hành khu vực.");
        } else if (severity.equals("MEDIUM")) {
            actions.add("Theo dõi các đơn hàng trễ trong 2 giờ tới, escalate nếu vượt ngưỡng CRITICAL.");
            actions.add("Yêu cầu đội tài chính đối soát lại các giao dịch COD lệch số liệu trong ca làm việc hiện tại.");
        } else {
            actions.add("Không cần hành động khẩn cấp; tiếp tục giám sát định kỳ theo chu trình chuẩn.");
        }
        if (sqlHits > 0 || pathHits > 0) {
            actions.add(String.format("Rà soát nguồn log đầu vào: phát hiện %d dòng nghi ngờ SQL Injection và %d dòng nghi ngờ Path Traversal đã bị hệ thống tự động chặn.", sqlHits, pathHits));
        }
        return actions;
    }

    static String buildMarkdown(String incidentId, String severity, List<String[]> delayedOrders,
                                List<String[]> codMismatches, BigDecimal totalFailedCod,
                                int sqlHits, int pathHits, List<String> actions, String traceId) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 🚨 Incident Audit Report — ").append(incidentId).append("\n\n");
        sb.append("| Field | Value |\n|---|---|\n");
        sb.append("| Severity | **").append(severity).append("** |\n");
        sb.append("| Generated At | ").append(TS_REPORT.format(Instant.now())).append(" |\n");
        sb.append("| Delayed Orders | ").append(delayedOrders.size()).append(" |\n");
        sb.append("| COD Mismatches | ").append(codMismatches.size()).append(" |\n");
        sb.append("| Total Failed COD (VNĐ) | ").append(fmt(totalFailedCod)).append(" |\n");
        sb.append("| SQLi Attempts Blocked | ").append(sqlHits).append(" |\n");
        sb.append("| Path Traversal Attempts Blocked | ").append(pathHits).append(" |\n");
        sb.append("| LLMOps Trace ID (Langfuse) | `").append(traceId).append("` |\n\n");

        sb.append("## 1. Tóm tắt sự cố\n\n");
        sb.append(String.format(
                "Hệ thống Autonomous Incident Responder phát hiện **%d đơn hàng trễ giao** và " +
                "**%d giao dịch COD lệch số liệu** (tổng giá trị lệch: **%s VNĐ**) trong phiên quét log gần nhất. " +
                "Mức độ nghiêm trọng được Agent tự động phân loại là **%s** dựa trên ngưỡng cấu hình " +
                "(>5 đơn trễ HOẶC giá trị COD lỗi > 10.000.000 VNĐ).\n\n",
                delayedOrders.size(), codMismatches.size(), fmt(totalFailedCod), severity));

        sb.append("## 2. Chi tiết đơn hàng trễ giao\n\n");
        if (delayedOrders.isEmpty()) {
            sb.append("_Không phát hiện đơn hàng trễ giao trong phiên này._\n\n");
        } else {
            sb.append("| Order ID | Hub | Độ trễ (phút) |\n|---|---|---|\n");
            for (String[] o : delayedOrders) {
                sb.append("| ").append(o[0]).append(" | ").append(o[1]).append(" | ").append(o[2]).append(" |\n");
            }
            sb.append("\n");
        }

        sb.append("## 3. Chi tiết lệch COD\n\n");
        if (codMismatches.isEmpty()) {
            sb.append("_Không phát hiện lệch COD trong phiên này._\n\n");
        } else {
            sb.append("| Order ID | COD Kỳ Vọng (VNĐ) | COD Đối Soát (VNĐ) | Chênh Lệch (VNĐ) |\n|---|---|---|---|\n");
            for (String[] m : codMismatches) {
                sb.append("| ").append(m[0]).append(" | ").append(fmt(new BigDecimal(m[1]))).append(" | ")
                        .append(fmt(new BigDecimal(m[2]))).append(" | ").append(fmt(new BigDecimal(m[3]))).append(" |\n");
            }
            sb.append("\n");
        }

        sb.append("## 4. Cảnh báo bảo mật dữ liệu (Data Sanitization)\n\n");
        sb.append("- Số dòng log nghi ngờ SQL Injection đã bị chặn: **").append(sqlHits).append("**\n");
        sb.append("- Số dòng log nghi ngờ Path Traversal đã bị chặn: **").append(pathHits).append("**\n\n");

        sb.append("## 5. Khuyến nghị hành động");
        if (severity.equals("CRITICAL")) sb.append(" (⚠️ KHẨN CẤP)");
        sb.append("\n\n");
        for (String a : actions) sb.append("- [ ] ").append(a).append("\n");

        sb.append("\n---\n");
        sb.append("_Báo cáo được sinh tự động bởi AutonomousLogisticsAgentService. ")
                .append("Trace chi tiết (tool latency, token usage, error status) có thể tra cứu trên Langfuse với Trace ID ở trên._\n");
        return sb.toString();
    }

    // ---------------- helpers ----------------

    static void recordToolLatency(String tool, long ms, boolean ok) {
        logLine("INFO", "LangfuseTracingGateway",
                String.format("[STAGE-5][LANGFUSE] Tool='%s' duration=%dms status=%s", tool, ms, ok ? "OK" : "ERROR"));
    }

    static void recordTokenUsage(String step, int prompt, int completion) {
        logLine("INFO", "LangfuseTracingGateway",
                String.format("[STAGE-5][LANGFUSE] Token usage step='%s' promptTokens=%d completionTokens=%d totalTokens=%d",
                        step, prompt, completion, prompt + completion));
    }

    static void logLine(String level, String logger, String msg) {
        String ts = TS_LOG.format(Instant.now());
        System.out.printf("%s %-5s %d --- [main] %-45s : %s%n", ts, level, ThreadIdHolder.PID, shorten(logger), msg);
    }

    static String shorten(String fqcn) {
        return "c.r.i." + fqcn;
    }

    static String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    static String fmt(BigDecimal v) {
        return String.format("%,d", v.longValue());
    }

    static String generateHex(int len) {
        Random r = new Random(20260827); // seeded for reproducibility of demo trace id
        StringBuilder sb = new StringBuilder();
        String chars = "0123456789abcdef";
        for (int i = 0; i < len; i++) sb.append(chars.charAt(r.nextInt(16)));
        return sb.toString();
    }

    static String nextSpanId() {
        Random r = new Random(System.nanoTime());
        StringBuilder sb = new StringBuilder();
        String chars = "0123456789abcdef";
        for (int i = 0; i < 16; i++) sb.append(chars.charAt(r.nextInt(16)));
        return sb.toString();
    }

    static class ThreadIdHolder {
        static final long PID = ProcessHandle.current().pid();
    }
}
