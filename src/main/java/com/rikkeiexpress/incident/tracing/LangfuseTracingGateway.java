package com.rikkeiexpress.incident.tracing;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * GIAI ĐOẠN 5 — LLMOPS OBSERVABILITY
 * Langfuse Tracing Gateway: điểm tổng hợp trace/span/metric cuối cùng của
 * phiên Agent trước khi được OTel Exporter đẩy lên Langfuse
 * (qua endpoint OTLP cấu hình tại management.otlp.tracing.endpoint).
 *
 * Lớp này wrap Micrometer Tracer để:
 *  - Ghi nhận span cha (root) cho toàn bộ agent session.
 *  - Ghi nhận độ trễ (latency) từng tool call như một Timer riêng.
 *  - Ghi nhận số lượng token tiêu thụ (ước tính/khai báo từ ChatClient response).
 *  - Đánh dấu status ERROR cho span nếu tool thất bại.
 */
@Component
public class LangfuseTracingGateway {

    private static final Logger log = LoggerFactory.getLogger(LangfuseTracingGateway.class);

    private final Tracer tracer;
    private final MeterRegistry meterRegistry;

    public LangfuseTracingGateway(Tracer tracer, MeterRegistry meterRegistry) {
        this.tracer = tracer;
        this.meterRegistry = meterRegistry;
    }

    public Span startSessionSpan(String incidentId) {
        Span span = tracer.nextSpan().name("autonomous-logistics-agent-session")
                .tag("incident.id", incidentId)
                .tag("service.name", "autonomous-logistics-incident-responder")
                .start();
        log.info("[STAGE-5][LANGFUSE] Bắt đầu session span traceId={} spanId={}",
                span.context().traceId(), span.context().spanId());
        return span;
    }

    public void recordToolLatency(String toolName, long durationMillis, boolean success) {
        Timer.builder("agent.tool.latency")
                .tag("tool", toolName)
                .tag("status", success ? "OK" : "ERROR")
                .register(meterRegistry)
                .record(durationMillis, TimeUnit.MILLISECONDS);

        Counter.builder("agent.tool.calls")
                .tag("tool", toolName)
                .tag("status", success ? "OK" : "ERROR")
                .register(meterRegistry)
                .increment();

        log.info("[STAGE-5][LANGFUSE] Tool='{}' duration={}ms status={}",
                toolName, durationMillis, success ? "OK" : "ERROR");
    }

    public void recordTokenUsage(String stepName, int promptTokens, int completionTokens) {
        meterRegistry.counter("agent.llm.tokens", "step", stepName, "type", "prompt")
                .increment(promptTokens);
        meterRegistry.counter("agent.llm.tokens", "step", stepName, "type", "completion")
                .increment(completionTokens);

        log.info("[STAGE-5][LANGFUSE] Token usage step='{}' promptTokens={} completionTokens={} totalTokens={}",
                stepName, promptTokens, completionTokens, promptTokens + completionTokens);
    }

    public void markSpanError(Span span, String toolName, Throwable error) {
        span.tag("error", "true");
        span.tag("error.tool", toolName);
        span.tag("error.message", String.valueOf(error.getMessage()));
        span.error(error);
        log.error("[STAGE-5][LANGFUSE] Span đánh dấu ERROR cho tool='{}': {}", toolName, error.getMessage());
    }

    public void endSessionSpan(Span span, String severity) {
        span.tag("incident.severity", severity);
        span.end();
        log.info("[STAGE-5][LANGFUSE] Kết thúc session span, đã đẩy trace lên Langfuse OTLP endpoint.");
    }
}
