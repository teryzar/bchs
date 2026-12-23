package org.ombr24.mb1.server.report;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/**
 * Тимчасовий запуск до появи вебінтерфейсу:
 * --spring.profiles.active=report --report.from=2026-12-01 [--report.to=2026-12-03]
 */
@Component
@Profile("report")
public class ReportRunner implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(ReportRunner.class);

    private final ReportService reportService;
    private final Environment environment;

    public ReportRunner(ReportService reportService, Environment environment) {
        this.reportService = reportService;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        LocalDate from = LocalDate.parse(environment.getRequiredProperty("report.from"));
        LocalDate to = LocalDate.parse(environment.getProperty("report.to", from.toString()));
        Path dir = Files.createDirectories(Path.of(environment.getProperty("report.dir", "out")));

        List<ReportFile> files = reportService.generate(from, to);
        for (ReportFile file : files) {
            Files.writeString(dir.resolve(file.name()), file.content());
        }
        logger.info("Сформовано файлів: {} ({})", files.size(), dir.toAbsolutePath());
    }
}
