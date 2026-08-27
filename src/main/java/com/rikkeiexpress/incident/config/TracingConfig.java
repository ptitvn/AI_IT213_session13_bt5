package com.rikkeiexpress.incident.config;

import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.aop.ObservedAspect;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Base64;

/**
 * Cấu hình OpenTelemetry SDK + Micrometer Tracing để đo lường toàn bộ trace
 * và span của phiên làm việc Agent, sau đó đẩy (export) qua giao thức OTLP
 * tới Langfuse Tracing Gateway.
 *
 * - Mỗi tool call (Ingestion / Sanitization / DB Audit / Archive) được bọc
 *   trong một Observation riêng (@ObservedAspect kích hoạt @Observed trên
 *   các method), tạo span con dưới session span.
 * - management.tracing.sampling.probability=1.0 đảm bảo 100% trace được ghi
 *   nhận trong môi trường incident-response (không sample bớt).
 */
@Configuration
public class TracingConfig {

    @Bean
    public OpenTelemetry openTelemetry(
            @Value("${management.otlp.tracing.endpoint}") String otlpEndpoint,
            @Value("${management.otlp.tracing.headers.Authorization:}") String authHeader) {

        OtlpGrpcSpanExporter exporter = OtlpGrpcSpanExporter.builder()
                .setEndpoint(otlpEndpoint)
                .addHeader("Authorization", authHeader)
                .build();

        SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).build())
                .build();

        return OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .build();
    }

    @Bean
    public Tracer micrometerTracer(OpenTelemetry openTelemetry) {
        io.opentelemetry.api.trace.Tracer otelTracer =
                openTelemetry.getTracer("autonomous-logistics-incident-responder");
        return new OtelTracer(otelTracer, new OtelTracer.OtelCurrentTraceContext(), event -> { });
    }

    @Bean
    public ObservedAspect observedAspect(ObservationRegistry observationRegistry) {
        // Cho phép dùng @Observed trên các method service để tự động tạo span con
        // (tool latency) gắn vào Observation cha của session hiện tại.
        return new ObservedAspect(observationRegistry);
    }

    /**
     * Tiện ích tạo Basic Auth header cho Langfuse (public_key:secret_key base64)
     * dùng khi cấu hình management.otlp.tracing.headers.Authorization.
     */
    public static String buildLangfuseBasicAuth(String publicKey, String secretKey) {
        String raw = publicKey + ":" + secretKey;
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes());
    }
}
