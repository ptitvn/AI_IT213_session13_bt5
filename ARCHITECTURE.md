# Sơ đồ Luồng Tương tác — Autonomous Incident Responder & Observability Suite

```
┌───────────────────────────────────────────────────────────────────────────────────────────┐
│                                   API CLIENT (Caller)                                       │
│           (RikkeiExpress Logistics Monitoring Platform / Ops Trigger Webhook)               │
└───────────────────────────────────────┬───────────────────────────────────────────────────┘
                                         │  POST /agent/incidents  { incidentId, logFilePath }
                                         ▼
┌───────────────────────────────────────────────────────────────────────────────────────────┐
│                     AutonomousLogisticsAgentService  (Orchestrator)                         │
│                              [ SESSION SPAN — Langfuse ]                                     │
│                                                                                               │
│  ┌───────────────────────────────────────────────────────────────────────────────────────┐  │
│  │ GIAI ĐOẠN 1 — INCIDENT INGESTION                                                       │  │
│  │   IncidentIngestionService.ingestFromFile()                                            │  │
│  │   • Đọc log thô (delivery events / COD webhook) từ FileSystem                          │  │
│  │   • Output: RawIncidentLog { sourceId, ingestedAt, rawLines[] }                         │  │
│  │   ⏱ span: incident.ingestion                                                            │  │
│  └───────────────────────────────────────────────┬───────────────────────────────────────┘  │
│                                                    ▼                                          │
│  ┌───────────────────────────────────────────────────────────────────────────────────────┐  │
│  │ GIAI ĐOẠN 2 — DATA SANITIZATION                                                         │  │
│  │   DataSanitizationService.sanitize()                                                    │  │
│  │   • Regex-filter SQL Injection (DROP/UNION/--/' OR '1'='1) & Path Traversal (../, /etc) │  │
│  │   • Output: SanitizedIncidentLog { cleanLines[], quarantinedLines[], counters }         │  │
│  │   ⏱ span: incident.sanitization                                                         │  │
│  └───────────────────────────────────────────────┬───────────────────────────────────────┘  │
│                                                    ▼                                          │
│  ┌───────────────────────────────────────────────────────────────────────────────────────┐  │
│  │ GIAI ĐOẠN 3 — DB AUDIT (đối soát Postgres)                                              │  │
│  │                                                                                          │  │
│  │   ┌─────────────────────────┐        MCP tool-call        ┌────────────────────────┐   │  │
│  │   │  Spring AI ChatClient    │ ───────────────────────────▶│  Postgres MCP Server   │   │  │
│  │   │  (PostgresAuditService)  │◀─────────────────────────── │  (read-only SQL audit) │   │  │
│  │   └─────────────────────────┘        query results         └────────────────────────┘   │  │
│  │   • Đối soát đơn trễ (DELAY_MIN) & lệch COD (COD_EXPECTED vs COD_RECONCILED)            │  │
│  │   • Output: DbAuditResult { delayedOrders[], codMismatches[], totalFailedCodVnd }       │  │
│  │   ⏱ span: incident.db-audit   |  mcp.server=postgres-audit-server                       │  │
│  └───────────────────────────────────────────────┬───────────────────────────────────────┘  │
│                                                    ▼                                          │
│              ┌───────────────────────────────────────────────────────┐                       │
│              │   SEVERITY CLASSIFICATION (in-process, no I/O)         │                       │
│              │   >5 đơn trễ  OR  COD lỗi > 10,000,000 VNĐ  → CRITICAL │                       │
│              │   >2 đơn trễ  OR  có lệch COD               → MEDIUM  │                       │
│              │   còn lại                                    → LOW     │                       │
│              └───────────────────────────────────────────────┬───────┘                       │
│                                                                ▼                              │
│  ┌───────────────────────────────────────────────────────────────────────────────────────┐  │
│  │ GIAI ĐOẠN 4 — ARCHIVAL & REPORTING                                                     │  │
│  │                                                                                          │  │
│  │   ┌─────────────────────────┐        MCP tool-call        ┌────────────────────────┐   │  │
│  │   │  Custom Archive Tool     │ ───────────────────────────▶│  FileSystem MCP Server │   │  │
│  │   │  (ArchiveFileSystemTool) │◀─────────────────────────── │  (write / gzip access) │   │  │
│  │   └─────────────────────────┘        write ack             └────────────────────────┘   │  │
│  │   • archiveRawLog()  → nén gzip log gốc  → *_raw.log.gz                                │  │
│  │   • writeReport()    → sinh & ghi Markdown → (CRITICAL_)incident_audit.md              │  │
│  │   ⏱ span: incident.archive.raw-log / incident.archive.report                            │  │
│  └───────────────────────────────────────────────┬───────────────────────────────────────┘  │
│                                                    ▼                                          │
│  ┌───────────────────────────────────────────────────────────────────────────────────────┐  │
│  │ GIAI ĐOẠN 5 — LLMOPS OBSERVABILITY                                                      │  │
│  │   LangfuseTracingGateway                                                                │  │
│  │   • recordToolLatency() cho từng tool ở giai đoạn 1-4 (duration + status OK/ERROR)      │  │
│  │   • recordTokenUsage() cho các bước có gọi LLM (audit reasoning, report generation)     │  │
│  │   • endSessionSpan() → đóng span cha, gắn severity, đẩy toàn bộ trace qua OTLP           │  │
│  └───────────────────────────────────────────────┬───────────────────────────────────────┘  │
└────────────────────────────────────────────────────┼───────────────────────────────────────┘
                                                       │  OTLP/gRPC export (batch span processor)
                                                       ▼
                                     ┌──────────────────────────────────┐
                                     │   Langfuse Tracing Gateway        │
                                     │   (cloud.langfuse.com / self-host)│
                                     │   • Trace / Span timeline         │
                                     │   • Tool latency dashboard        │
                                     │   • Token usage & cost dashboard  │
                                     │   • Error-rate alerting           │
                                     └──────────────────────────────────┘
```

## Ranh giới thành phần (Component Boundaries)

| Thành phần | Vai trò | Giao thức |
|---|---|---|
| **API Client** | Kích hoạt agent khi phát hiện Critical Delivery Delay / COD bất thường | HTTP REST → Orchestrator |
| **Spring AI ChatClient** | Cầu nối giữa Agent và các MCP Tool (reasoning + tool-calling) | In-process Java, function-calling |
| **Postgres MCP Server** | Thực thi câu lệnh đối soát read-only trên DB đơn hàng/COD | MCP (stdio/SSE) |
| **FileSystem MCP Server** | Ghi file nén log & báo cáo Markdown xuống archive storage | MCP (stdio/SSE) |
| **Custom Archive Tool** | Logic nghiệp vụ nén gzip + build nội dung Markdown report | In-process Java |
| **Langfuse Tracing Gateway** | Thu thập & hiển thị trace/span/metrics/token usage của toàn phiên | OTLP/gRPC |
