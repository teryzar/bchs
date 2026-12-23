package org.ombr24.mb1.server.web;

import org.ombr24.mb1.server.report.ReportFile;
import org.ombr24.mb1.server.report.ReportService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Номери звітів, формування та завантаження файлів. */
@Controller
@ConditionalOnWebApplication
public class ReportsController {

    public record Number(long divisionId, String division, String number) {
    }

    public record Stored(long id, LocalDate reportDate, String fileName, String createdAt) {
    }

    private final ReportService reports;
    private final JdbcClient jdbc;
    private final AuditLog audit;

    public ReportsController(ReportService reports, JdbcClient jdbc, AuditLog audit) {
        this.reports = reports;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/reports")
    String page(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                Model model) {
        LocalDate shown = date != null ? date : LocalDate.now();
        model.addAttribute("date", shown);
        model.addAttribute("numbers", jdbc.sql("""
                        SELECT d.id AS division_id, d.name AS division, r.number
                        FROM division d
                        LEFT JOIN report_number r ON r.division_id = d.id AND r.report_date = ?
                        ORDER BY d.name""")
                .param(shown).query(Number.class).list());
        model.addAttribute("stored", jdbc.sql("""
                        SELECT id, report_date, file_name,
                               to_char(created_at AT TIME ZONE 'Europe/Kyiv', 'DD.MM.YYYY HH24:MI:SS') AS created_at
                        FROM generated_report WHERE report_date = ? ORDER BY id DESC""")
                .param(shown).query(Stored.class).list());
        return "reports";
    }

    /** Поля number-<id підрозділу>; порожнє поле прибирає номер. */
    @PostMapping("/reports/numbers")
    @Transactional
    public String numbers(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                          @RequestParam Map<String, String> fields,
                          Principal user, RedirectAttributes redirect) {
        fields.forEach((key, value) -> {
            if (!key.startsWith("number-")) {
                return;
            }
            long division = Long.parseLong(key.substring("number-".length()));
            String number = value.strip();
            String old = jdbc.sql("SELECT number FROM report_number WHERE division_id = ? AND report_date = ?")
                    .params(division, date).query(String.class).optional().orElse("");
            if (old.equals(number)) {
                return;
            }
            if (number.isEmpty()) {
                jdbc.sql("DELETE FROM report_number WHERE division_id = ? AND report_date = ?")
                        .params(division, date).update();
            } else {
                jdbc.sql("""
                                INSERT INTO report_number (division_id, report_date, number) VALUES (?, ?, ?)
                                ON CONFLICT (division_id, report_date) DO UPDATE SET number = excluded.number""")
                        .params(division, date, number).update();
            }
            audit.write(user.getName(), "report.number", null, date, old, "підрозділ " + division + ": " + number);
        });
        redirect.addFlashAttribute("message", "Номери збережено");
        redirect.addAttribute("date", date.toString());
        return "redirect:/reports";
    }

    @PostMapping("/reports/generate")
    Object generate(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                    Principal user, RedirectAttributes redirect) throws IOException {
        try {
            if (ChronoUnit.DAYS.between(from, to) > 30) {
                throw new IllegalArgumentException("Не більше 31 дня за раз");
            }
            List<ReportFile> files = reports.generate(from, to);
            audit.write(user.getName(), "report.generate", null, from, null, "по " + to);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
                for (ReportFile file : files) {
                    zip.putNextEntry(new ZipEntry(file.name()));
                    zip.write(file.content().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
            return download("zvity-" + from + "_" + to + ".zip", "application/zip", bytes.toByteArray());
        } catch (IllegalArgumentException | IllegalStateException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            redirect.addAttribute("date", from.toString());
            return "redirect:/reports";
        }
    }

    @GetMapping("/reports/file/{id}")
    ResponseEntity<byte[]> file(@PathVariable long id) {
        ReportFile file = jdbc.sql("""
                        SELECT report_date AS date, file_name AS name, content
                        FROM generated_report WHERE id = ?""")
                .param(id).query(ReportFile.class).optional()
                .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        return download(file.name(), "application/octet-stream", file.content().getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseEntity<byte[]> download(String name, String type, byte[] body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(body);
    }
}
