package com.rikkeiexpress.incident.service;

import com.rikkeiexpress.incident.model.RawIncidentLog;
import com.rikkeiexpress.incident.model.SanitizedIncidentLog;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * GIAI ĐOẠN 2 — DATA SANITIZATION
 * Lọc các dòng log nghi ngờ chứa payload SQL Injection hoặc Path Traversal
 * trước khi log được dùng để build câu lệnh đối soát ở Postgres MCP Server
 * (giai đoạn 3), nhằm chống lệnh injection gián tiếp qua nội dung log
 * (indirect prompt/SQL injection qua dữ liệu bên thứ ba).
 */
@Service
public class DataSanitizationService {

    private static final Logger log = LoggerFactory.getLogger(DataSanitizationService.class);

    private static final Pattern SQL_INJECTION_PATTERN = Pattern.compile(
            "(?i)(;\\s*(drop|delete|truncate)\\s+table|union\\s+select|--\\s*$|/\\*.*\\*/|'\\s*or\\s+'1'\\s*=\\s*'1|xp_cmdshell)"
    );

    private static final Pattern PATH_TRAVERSAL_PATTERN = Pattern.compile(
            "(\\.\\./|\\.\\.\\\\|/etc/passwd|/etc/shadow|~/\\.ssh|file://|\\\\windows\\\\system32)",
            Pattern.CASE_INSENSITIVE
    );

    private final ObservationRegistry observationRegistry;

    public DataSanitizationService(ObservationRegistry observationRegistry) {
        this.observationRegistry = observationRegistry;
    }





    public SanitizedIncidentLog sanitize(RawIncidentLog rawLog) {
        return Observation.createNotStarted("incident.sanitization", observationRegistry)
                .lowCardinalityKeyValue("stage", "sanitization")
                .observe(() -> {
                    List<String> clean = new ArrayList<>();
                    List<String> quarantined = new ArrayList<>();
                    int sqlHits = 0;
                    int pathHits = 0;

                    for (String line : rawLog.rawLines()) {
                        boolean isSql = SQL_INJECTION_PATTERN.matcher(line).find();
                        boolean isPath = PATH_TRAVERSAL_PATTERN.matcher(line).find();

                        if (isSql || isPath) {
                            quarantined.add(line);
                            if (isSql) sqlHits++;
                            if (isPath) pathHits++;
                            log.warn("[STAGE-2][SANITIZATION] Chặn dòng log nghi ngờ ({}): {}",
                                    isSql ? "SQL-INJECTION" : "PATH-TRAVERSAL",
                                    truncate(line));
                        } else {
                            clean.add(line);
                        }
                    }

                    log.info("[STAGE-2][SANITIZATION] Hoàn tất: {} dòng sạch, {} dòng bị cách ly " +
                                    "(SQLi={}, PathTraversal={})",
                            clean.size(), quarantined.size(), sqlHits, pathHits);

                    return new SanitizedIncidentLog(clean, quarantined, sqlHits, pathHits);
                });
    }

    private String truncate(String s) {
        return s.length() > 90 ? s.substring(0, 90) + "..." : s;
    }
}
