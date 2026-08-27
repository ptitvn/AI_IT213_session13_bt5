package com.rikkeiexpress.incident.tool;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * GIAI ĐOẠN 4 — ARCHIVAL & REPORTING
 * Custom Archive Tool: nén log gốc (gzip) và ghi báo cáo Markdown xuống
 * thư mục lưu trữ. Trong triển khai thực tế, thao tác ghi file được ủy
 * quyền qua FileSystem MCP Server (filesystem-archive-server) để agent
 * không cần quyền truy cập file trực tiếp.
 */
@Component
public class ArchiveFileSystemTool {

    private static final Logger log = LoggerFactory.getLogger(ArchiveFileSystemTool.class);

    private final Path archiveDir;
    private final ObservationRegistry observationRegistry;

    public ArchiveFileSystemTool(@Value("${rikkei.incident.archive-dir:/var/rikkei/incident-archive}") String archiveDir,
                                  ObservationRegistry observationRegistry) {
        this.archiveDir = Paths.get(archiveDir);
        this.observationRegistry = observationRegistry;
    }

    public String archiveRawLog(String incidentId, List<String> rawLines) {
        return Observation.createNotStarted("incident.archive.raw-log", observationRegistry)
                .lowCardinalityKeyValue("stage", "archival")
                .lowCardinalityKeyValue("mcp.server", "filesystem-archive-server")
                .observe(() -> {
                    try {
                        Files.createDirectories(archiveDir);
                        Path gzPath = archiveDir.resolve(incidentId + "_raw.log.gz");
                        try (var fos = Files.newOutputStream(gzPath);
                             var gzos = new GzipCompressorOutputStream(fos)) {
                            for (String line : rawLines) {
                                gzos.write((line + System.lineSeparator()).getBytes());
                            }
                        }
                        log.info("[STAGE-4][ARCHIVAL] (FileSystem MCP Server) Đã nén log gốc -> {}", gzPath);
                        return gzPath.toString();
                    } catch (IOException e) {
                        log.error("[STAGE-4][ARCHIVAL] Lỗi nén log gốc: {}", e.getMessage());
                        throw new ArchiveException("Không thể nén log gốc cho incident " + incidentId, e);
                    }
                });
    }

    public String writeReport(String incidentId, String markdownContent) {
        return Observation.createNotStarted("incident.archive.report", observationRegistry)
                .lowCardinalityKeyValue("stage", "reporting")
                .lowCardinalityKeyValue("mcp.server", "filesystem-archive-server")
                .observe(() -> {
                    try {
                        Files.createDirectories(archiveDir);
                        Path reportPath = archiveDir.resolve(incidentId + "_incident_audit.md");
                        Path tmp = Files.createTempFile(archiveDir, "report-", ".tmp");
                        Files.writeString(tmp, markdownContent);
                        Files.move(tmp, reportPath, StandardCopyOption.REPLACE_EXISTING);
                        log.info("[STAGE-4][REPORTING] (FileSystem MCP Server) Đã ghi báo cáo Markdown -> {}", reportPath);
                        return reportPath.toString();
                    } catch (IOException e) {
                        log.error("[STAGE-4][REPORTING] Lỗi ghi báo cáo: {}", e.getMessage());
                        throw new ArchiveException("Không thể ghi báo cáo cho incident " + incidentId, e);
                    }
                });
    }

    public static class ArchiveException extends RuntimeException {
        public ArchiveException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
