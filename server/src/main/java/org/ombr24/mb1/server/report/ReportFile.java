package org.ombr24.mb1.server.report;

import java.time.LocalDate;

public record ReportFile(LocalDate date, String name, String content) {
}
