package com.rikkeiexpress.incident.service;

import com.rikkeiexpress.incident.model.RawIncidentLog;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * GIAI ĐOẠN 1 — INCIDENT INGESTION
 * Đọc log sự cố thô từ nguồn (file log giao vận / webhook COD) và bọc lại
 * thành RawIncidentLog để đưa vào pipeline. Mọi lệnh gọi được bọc trong
 * một Micrometer Observation span riêng để phục vụ tracing (giai đoạn 5).
 */
@Service
public class IncidentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(IncidentIngestionService.class);

    private final ObservationRegistry observationRegistry;

    public IncidentIngestionService(ObservationRegistry observationRegistry) {
        this.observationRegistry = observationRegistry;
    }

    public RawIncidentLog ingestFromFile(String sourceId, Path logFilePath) {
        return Observation.createNotStarted("incident.ingestion", observationRegistry)
                .lowCardinalityKeyValue("stage", "ingestion")
                .lowCardinalityKeyValue("source", sourceId)
                .observe(() -> {
                    try {
                        List<String> lines = Files.readAllLines(logFilePath);
                        log.info("[STAGE-1][INGESTION] Đã đọc {} dòng log từ nguồn '{}' ({})",
                                lines.size(), sourceId, logFilePath);
                        return new RawIncidentLog(sourceId, Instant.now(), lines);
                    } catch (IOException e) {
                        log.error("[STAGE-1][INGESTION] Lỗi đọc log từ {}: {}", logFilePath, e.getMessage());
                        throw new IngestionException("Không thể đọc file log sự cố: " + logFilePath, e);
                    }
                });
    }

    public static class IngestionException extends RuntimeException {
        public IngestionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
