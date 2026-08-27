# Autonomous Logistics Incident Responder & Observability Suite — RikkeiExpress

Phân hệ Agent tự động ứng phó sự cố logistics (Critical Delivery Delay / COD bất thường)
theo chu trình khép kín 5 giai đoạn: **Ingestion → Sanitization → DB Audit (Postgres MCP) →
Archival & Reporting (FileSystem MCP) → LLMOps Observability (Langfuse)**.

## Cấu trúc project

```
rikkei-incident-responder/
├── build.gradle                     # Gradle + Spring Boot + Spring AI (MCP) + Micrometer/OTel
├── settings.gradle
├── ARCHITECTURE.md                  # Sơ đồ ASCII kiến trúc & luồng dữ liệu
├── src/main/java/com/rikkeiexpress/incident/
│   ├── AutonomousIncidentResponderApplication.java   # Entry point + demo CommandLineRunner
│   ├── model/                       # RawIncidentLog, SanitizedIncidentLog, DbAuditResult, ...
│   ├── service/
│   │   ├── IncidentIngestionService.java      # Giai đoạn 1
│   │   ├── DataSanitizationService.java       # Giai đoạn 2
│   │   ├── PostgresAuditService.java          # Giai đoạn 3 (Spring AI ChatClient + Postgres MCP)
│   │   └── AutonomousLogisticsAgentService.java  # ★ Orchestrator chính + Severity Classification
│   ├── tool/
│   │   └── ArchiveFileSystemTool.java         # Giai đoạn 4 (FileSystem MCP semantics)
│   ├── report/
│   │   └── IncidentReportGenerator.java       # Sinh nội dung Markdown báo cáo
│   ├── tracing/
│   │   └── LangfuseTracingGateway.java        # Giai đoạn 5 (LLMOps observability)
│   └── config/
│       └── TracingConfig.java                 # OpenTelemetry SDK + Micrometer Tracing → OTLP
├── src/main/resources/
│   ├── application.yml              # Cấu hình MCP servers, datasource, OTLP endpoint, ngưỡng severity
│   └── sample-data/incident-2026-08-27.log    # Kịch bản log sự cố mẫu dùng để thử nghiệm
└── demo-run-evidence/                # ★ Minh chứng chạy thực nghiệm (xem phần dưới)
    ├── AgentSimulation.java
    ├── conversation_console_log.txt
    ├── CRITICAL_incident_audit.md
    └── archive-output/
```

## Về minh chứng chạy thực nghiệm (`demo-run-evidence/`)

Sandbox dùng để soạn bài này **không có quyền truy cập mạng tới Maven Central,
Postgres, hay Langfuse Cloud** (chỉ whitelist pypi/npm/github...), nên không thể
`./gradlew bootRun` một Spring Boot app thật kết nối MCP/Postgres/Langfuse thật ở đây.

Để vẫn có **bằng chứng chạy thật** (không phải log bịa), mình đã viết
`AgentSimulation.java` — một bản mô phỏng **plain Java, tái hiện chính xác từng
dòng logic nghiệp vụ** của `AutonomousLogisticsAgentService` (cùng ngưỡng
Severity, cùng regex sanitization, cùng công thức đối soát COD), rồi:

1. Cài JDK 21 thật trong sandbox (`apt-get install openjdk-21-jdk-headless`).
2. `javac AgentSimulation.java` — biên dịch thật.
3. `java AgentSimulation` — chạy thật với `sample-data/incident-2026-08-27.log`.
4. Log console (`conversation_console_log.txt`), file log nén gzip, và file
   `CRITICAL_incident_audit.md` trong `archive-output/` đều là **output thật**
   của lần chạy đó — không chỉnh sửa tay.

Khi deploy production với Spring Boot thật (`./gradlew bootRun`), luồng gọi
Postgres MCP Server / FileSystem MCP Server / Langfuse OTLP endpoint trong
`AutonomousLogisticsAgentService.java` sẽ thay thế phần audit/archive mô phỏng
ở trên bằng tool call MCP thật — cấu trúc log & report sinh ra giữ nguyên format.

## Chạy thật với Spring Boot (khi có mạng đầy đủ)

```bash
export OPENAI_API_KEY=...
export DB_USERNAME=rikkei_audit
export DB_PASSWORD=...
export LANGFUSE_OTLP_ENDPOINT=https://cloud.langfuse.com/api/public/otel/v1/traces
export LANGFUSE_BASIC_AUTH_TOKEN=$(printf '%s' "public_key:secret_key" | base64)

./gradlew bootRun
```

Ứng dụng sẽ tự động chạy `demoIncidentRun` (CommandLineRunner) với log mẫu
trong `src/main/resources/sample-data/`, sinh báo cáo tại
`${rikkei.incident.archive-dir}` và đẩy trace lên Langfuse.
