package com.productivity.task.service;

import com.productivity.framework.port.TaskSpreadsheetPort;
import java.io.IOException;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

/**
 * Adapter bridging {@link TaskSpreadsheetPort} to task CSV/Excel exporters until export logic is relocated.
 */
@Service
public class TaskSpreadsheetService implements TaskSpreadsheetPort {
    private final TaskCsvExport csvExport;
    private final TaskExcelExport excelExport;

    public TaskSpreadsheetService(TaskCsvExport csvExport, TaskExcelExport excelExport) {
        this.csvExport = csvExport;
        this.excelExport = excelExport;
    }

    @Override
    public byte[] taskCsv(Long id) {
        return csvExport.task(id);
    }

    @Override
    public byte[] allTasksCsv() {
        return csvExport.allTasks();
    }

    @Override
    public byte[] completedCsv(String query, Long category, LocalDate from, LocalDate to) {
        return csvExport.completed(query, category, from, to);
    }

    @Override
    public byte[] taskXlsx(Long id) throws IOException {
        return excelExport.task(id);
    }

    @Override
    public byte[] allTasksXlsx() throws IOException {
        return excelExport.allTasks();
    }

    @Override
    public byte[] completedXlsx(String query, Long category, LocalDate from, LocalDate to) throws IOException {
        return excelExport.completed(query, category, from, to);
    }
}
