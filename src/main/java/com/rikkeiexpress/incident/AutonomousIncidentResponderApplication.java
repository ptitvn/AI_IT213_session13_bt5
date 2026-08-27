package com.rikkeiexpress.incident;

import com.rikkeiexpress.incident.model.IncidentReport;
import com.rikkeiexpress.incident.service.AutonomousLogisticsAgentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.nio.file.Path;

@SpringBootApplication
public class AutonomousIncidentResponderApplication {

    private static final Logger log = LoggerFactory.getLogger(AutonomousIncidentResponderApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(AutonomousIncidentResponderApplication.class, args);
    }

    /**
     * Demo runner: khi ứng dụng khởi động, tự động chạy thử nghiệm quy trình
     * với kịch bản log sự cố mẫu (classpath: sample-data/incident-2026-08-27.log).
     */
    @org.springframework.context.annotation.Bean
    public CommandLineRunner demoIncidentRun(AutonomousLogisticsAgentService agentService) {
        return args -> {
            Path sampleLog = Path.of("src/main/resources/sample-data/incident-2026-08-27.log");
            IncidentReport report = agentService.handleIncident("INC-20260827-0091", sampleLog);
            log.info("Demo run kết thúc. Severity={}, Report={}", report.severity(), report.archivedReportPath());
        };
    }
}
