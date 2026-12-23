package org.ombr24.mb1.server.importer;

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
import java.util.*;

/**
 * Запуск: --spring.profiles.active=import --import.dir=/шлях/до/файлів
 * Без --import.apply=true тільки перевіряє файли і пише список спірних рядків.
 */
@Component
@Profile("import")
public class ImportRunner implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(ImportRunner.class);

    /** Ті самі значення, що й у класі Reporters консольної програми. */
    private static final Map<String, String> REPORTER_TITLES = Map.ofEntries(
            Map.entry("1 мр", "командира 1 мр"),
            Map.entry("2 мр", "командира 2 мр"),
            Map.entry("3 мр", "командира 3 мр"),
            Map.entry("мінбатр", "командира мінбатр"),
            Map.entry("РБАК", "командира рБпАК"),
            Map.entry("вптрк", "командира вПТРК"),
            Map.entry("ГВ", "командира гв"),
            Map.entry("кулв", "командира кулв"),
            Map.entry("зрв", "командира зрв"),
            Map.entry("РВ", "командира рв"),
            Map.entry("ісв", "командира ісв"),
            Map.entry("ВРЕБ", "командира відРЕБ"),
            Map.entry("вз", "командира вз"),
            Map.entry("втз", "командира втз"),
            Map.entry("вмз", "командира вмз"),
            Map.entry("мп", "начальника мп"));

    private final ImportService importService;
    private final Environment environment;

    public ImportRunner(ImportService importService, Environment environment) {
        this.importService = importService;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        Path dir = Path.of(environment.getRequiredProperty("import.dir"));
        ImportData data = new ExcelImportParser().parse(
                file(dir, "import.input", "1.xlsx"), file(dir, "import.numbers", "numbers.xlsx"));

        Set<String> positions70 = new HashSet<>(lines(file(dir, "import.positions70", "positions70.txt")));
        Map<String, String> commanderTitles = new HashMap<>();
        for (String line : lines(file(dir, "import.commanders", "commanders.txt"))) {
            String[] parts = line.split(":", 2);
            if (parts.length == 2) {
                commanderTitles.putIfAbsent(parts[0].strip(), parts[1].strip());
            }
        }

        // Список містить ПІБ, тому пишемо його у файл поруч із даними, а не в лог
        Path report = dir.resolve("import-issues.txt");
        Files.write(report, data.issues());
        logger.info("Знайдено: підрозділів {}, людей {}, придань {}, номерів звітів {}. Спірних місць: {} ({})",
                data.divisions().size(), data.persons().size(), data.attachments().size(),
                data.reportNumbers().size(), data.issues().size(), report);

        if (environment.getProperty("import.apply", Boolean.class, false)) {
            importService.save(data, positions70, commanderTitles, REPORTER_TITLES);
            logger.info("Дані записано в базу");
        } else {
            logger.info("Це перевірка, в базу нічого не записано. Для запису додайте --import.apply=true");
        }
    }

    private Path file(Path dir, String property, String defaultName) {
        return dir.resolve(environment.getProperty(property, defaultName));
    }

    private static List<String> lines(Path path) throws IOException {
        return Files.readAllLines(path).stream()
                .map(line -> line.replace("\uFEFF", "").strip())
                .filter(line -> !line.isEmpty())
                .toList();
    }
}
