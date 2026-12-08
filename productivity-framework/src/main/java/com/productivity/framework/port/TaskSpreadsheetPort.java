package com.productivity.framework.port;

import java.io.IOException;
import java.time.LocalDate;

/**
 * Port exposing CSV and Excel export generation across modules without reverse app coupling.
 */
public interface TaskSpreadsheetPort {
    byte[] taskCsv(Long id);

    byte[] allTasksCsv();

    byte[] completedCsv(String query, Long category, LocalDate from, LocalDate to);

    byte[] taskXlsx(Long id) throws IOException;

    byte[] allTasksXlsx() throws IOException;

    byte[] completedXlsx(String query, Long category, LocalDate from, LocalDate to) throws IOException;
}
