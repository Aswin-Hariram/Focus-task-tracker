package com.productivity.app.service;

import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.category.entity.Category;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.service.ProgressService;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.service.TaskService;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TaskExcelExportTest {

    @Test
    void combinesNotesAndLinksAcrossStatusesAndUpdatesIntoSameCell() throws Exception {
        var data = mock(TaskExportData.class);
        var export = new TaskExcelExport(data);

        var category = new Category();
        category.setId(5L);
        category.setName("Engineering");
        category.setColor("#2563EB");

        var task = new Task();
        task.setId(10L);
        task.setName("Ship Excel export");
        task.setDescription("Task overview https://docs.example.com/overview");
        task.setCategory(category);
        task.setPriority(Priority.HIGH);
        task.setStatus(TaskStatus.COMPLETED);
        task.setPlannedDate(LocalDate.of(2026, 12, 1));
        task.setCompletedAt(LocalDateTime.of(2026, 12, 5, 17, 30));
        task.setCompletionNote("Shipped to production");
        task.setIteration(2);

        var inProgressUpdate = new ProgressUpdate();
        inProgressUpdate.setId(101L);
        inProgressUpdate.setTask(task);
        inProgressUpdate.setIteration(2);
        inProgressUpdate.setRecordedAt(LocalDateTime.of(2026, 12, 2, 10, 0));
        inProgressUpdate.setDescription("Implemented workbook styles");
        inProgressUpdate.setReminder("Verify frozen columns");

        var standaloneUpdate = new ProgressUpdate();
        standaloneUpdate.setId(102L);
        standaloneUpdate.setTask(task);
        standaloneUpdate.setIteration(2);
        standaloneUpdate.setRecordedAt(LocalDateTime.of(2026, 12, 3, 14, 0));
        standaloneUpdate.setDescription("Added formula support https://docs.example.com/formulas");

        var blockedUpdate = new ProgressUpdate();
        blockedUpdate.setId(103L);
        blockedUpdate.setTask(task);
        blockedUpdate.setIteration(2);
        blockedUpdate.setRecordedAt(LocalDateTime.of(2026, 12, 4, 9, 0));
        blockedUpdate.setDescription("Waiting for QA sign-off");

        var completedUpdate = new ProgressUpdate();
        completedUpdate.setId(104L);
        completedUpdate.setTask(task);
        completedUpdate.setIteration(2);
        completedUpdate.setRecordedAt(LocalDateTime.of(2026, 12, 5, 17, 30));
        completedUpdate.setDescription("Shipped to production");

        var inProgressEvent = new TaskActivity(10L, task.getName(), 5L, "Engineering", "#2563EB",
                TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START,
                LocalDateTime.of(2026, 12, 2, 10, 0), null);
        inProgressEvent.setId(201L);
        inProgressEvent.setProgressUpdateId(101L);

        var blockedEvent = new TaskActivity(10L, task.getName(), 5L, "Engineering", "#2563EB",
                TaskActivity.Action.STATUS_CHANGED, TaskStatus.BLOCKED, TaskStatus.IN_PROGRESS,
                LocalDateTime.of(2026, 12, 4, 9, 0), null);
        blockedEvent.setId(202L);
        blockedEvent.setProgressUpdateId(103L);

        var completedEvent = new TaskActivity(10L, task.getName(), 5L, "Engineering", "#2563EB",
                TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED, TaskStatus.BLOCKED,
                LocalDateTime.of(2026, 12, 5, 17, 30), "Shipped to production");
        completedEvent.setId(203L);
        completedEvent.setProgressUpdateId(104L);

        var iteration1 = new TaskIteration();
        iteration1.setIterationNumber(1);
        iteration1.setStartedAt(LocalDateTime.of(2026, 12, 1, 9, 0));
        iteration1.setCompletedAt(LocalDateTime.of(2026, 12, 1, 18, 0));
        iteration1.setCompletionNote("Initial draft completed");

        var session = new TaskTimeLog(
                task,
                LocalDateTime.of(2026, 12, 3, 11, 0),
                LocalDateTime.of(2026, 12, 3, 12, 0),
                3600,
                "Paired with QA on test fixtures"
        );

        var taskLink = new ReferenceLink();
        taskLink.setId(301L);
        taskLink.setTaskId(10L);
        taskLink.setLabel("Spec");
        taskLink.setUrl("https://example.com/spec");
        taskLink.restoreAuditTimestamps(LocalDateTime.of(2026, 12, 1, 9, 5), null);

        var inProgressLink = new ReferenceLink();
        inProgressLink.setId(302L);
        inProgressLink.setTaskId(10L);
        inProgressLink.setProgressUpdateId(101L);
        inProgressLink.setLabel("PR #12");
        inProgressLink.setUrl("https://github.com/org/repo/pull/12");
        inProgressLink.restoreAuditTimestamps(LocalDateTime.of(2026, 12, 2, 10, 5), null);

        var blockedLink = new ReferenceLink();
        blockedLink.setId(303L);
        blockedLink.setTaskId(10L);
        blockedLink.setProgressUpdateId(103L);
        blockedLink.setLabel("https://tracker.example.com/issue/9");
        blockedLink.setUrl("https://tracker.example.com/issue/9");
        blockedLink.restoreAuditTimestamps(LocalDateTime.of(2026, 12, 4, 9, 5), null);

        when(data.task(10L)).thenReturn(List.of(task));
        when(data.details(10L)).thenReturn(new TaskExportData.Details(
                List.of(completedUpdate, blockedUpdate, standaloneUpdate, inProgressUpdate),
                List.of(completedEvent, blockedEvent, inProgressEvent),
                List.of(iteration1),
                List.of(session),
                List.of(blockedLink, inProgressLink, taskLink),
                List.of()
        ));

        byte[] bytes = export.task(10L);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = book.getSheet("Tasks");
            var row = sheet.getRow(3);

            assertThat(row.getCell(1).getStringCellValue()).isEqualTo("Ship Excel export (reopened)");

            String notesCell = row.getCell(9).getStringCellValue();
            assertThat(notesCell).contains("[In progress] Implemented workbook styles | Reminder: Verify frozen columns");
            assertThat(notesCell).contains("[Iteration 2 update] Added formula support https://docs.example.com/formulas");
            assertThat(notesCell).contains("[Blocked/Closed] Waiting for QA sign-off");
            assertThat(notesCell).contains("[Completed] Shipped to production");
            assertThat(notesCell).contains("[Iteration 1 · Completed] Initial draft completed");
            assertThat(notesCell).contains("[Work session] Paired with QA on test fixtures");
            assertThat(notesCell.split("Shipped to production", -1)).hasSize(2);

            String linksCell = row.getCell(10).getStringCellValue();
            assertThat(linksCell).contains("Spec: https://example.com/spec");
            assertThat(linksCell).contains("[In progress] PR #12: https://github.com/org/repo/pull/12");
            assertThat(linksCell).contains("[Blocked/Closed] https://tracker.example.com/issue/9");
            assertThat(linksCell).contains("https://docs.example.com/overview");
            assertThat(linksCell).contains("https://docs.example.com/formulas");
            assertThat(row.getCell(10).getHyperlink().getType()).isEqualTo(HyperlinkType.DOCUMENT);
            assertThat(row.getCell(10).getHyperlink().getAddress()).isEqualTo("'Reference Links'!A4");

            assertThat(row.getCell(1).getCellStyle().getFont().getFontName()).isEqualTo("Inter");
            assertThat(row.getCell(1).getCellStyle().getBorderBottom()).isEqualTo(BorderStyle.THIN);
            assertThat(sheet.getRow(2).getCell(1).getCellStyle().getBorderBottom()).isEqualTo(BorderStyle.THIN);
            assertThat(row.getCell(8).getStringCellValue()).isEqualTo("Engineering");
            assertThat(row.getCell(8).getCellStyle().getFillPattern()).isEqualTo(FillPatternType.SOLID_FOREGROUND);
            assertThat(row.getCell(8).getCellStyle().getFillForegroundXSSFColor().getARGBHex()).isEqualTo("FFE0E9FC");
            assertThat(row.getCell(8).getCellStyle().getFont().getBold()).isTrue();
            assertThat(row.getCell(22).getStringCellValue()).isEqualTo("#2563EB");
            assertThat(row.getCell(22).getCellStyle().getFillForegroundXSSFColor().getARGBHex()).isEqualTo("FF2563EB");
            assertThat(row.getCell(22).getCellStyle().getFont().getXSSFColor().getARGBHex()).isEqualTo("FFFFFFFF");
            var cf = sheet.getSheetConditionalFormatting();
            assertThat(cf.getNumConditionalFormattings()).isEqualTo(7);
            assertThat(cf.getConditionalFormattingAt(3).getRule(0).getFormula1()).isEqualTo("$F4=\"High\"");
            assertThat(cf.getConditionalFormattingAt(3).getRule(0).getPatternFormatting().getFillForegroundColorColor().getARGBHex()).isEqualTo("FFFEE2E2");
            assertThat(cf.getConditionalFormattingAt(4).getRule(0).getFormula1()).isEqualTo("$F4=\"Medium\"");
            assertThat(cf.getConditionalFormattingAt(5).getRule(0).getFormula1()).isEqualTo("$F4=\"Low\"");
            assertThat(sheet.getTables()).hasSize(1);
            var table = sheet.getTables().get(0);
            assertThat(table.getName()).isEqualTo("TasksTable");
            assertThat(table.getStyleName()).isEqualTo("TableStyleMedium2");
            assertThat(table.getCTTable().getAutoFilter().getRef()).isEqualTo("A3:X4");
            assertThat(sheet.getPrintSetup().getLandscape()).isTrue();
            assertThat(sheet.getFitToPage()).isTrue();
            assertThat(sheet.getPrintSetup().getFitWidth()).isEqualTo((short) 1);
            assertThat(sheet.getPrintSetup().getFitHeight()).isEqualTo((short) 0);
            assertThat(sheet.getRepeatingRows().formatAsString()).isEqualTo("3:3");
        }
    }

    @Test
    void keepsSingleCompletionNotePlainAndSingleLinkClickable() throws Exception {
        var data = mock(TaskExportData.class);
        var export = new TaskExcelExport(data);

        var category = new Category();
        category.setId(2L);
        category.setName("Ops");
        category.setColor("#16A34A");

        var task = new Task();
        task.setId(20L);
        task.setName("Rotate keys");
        task.setCategory(category);
        task.setPriority(Priority.MEDIUM);
        task.setStatus(TaskStatus.COMPLETED);
        task.setCompletionNote("Rotated all service tokens");

        var link = new ReferenceLink();
        link.setId(401L);
        link.setTaskId(20L);
        link.setProgressUpdateId(99L);
        link.setLabel("Runbook");
        link.setUrl("https://example.com/runbook");

        when(data.allTasks()).thenReturn(List.of(task));
        when(data.details(20L)).thenReturn(new TaskExportData.Details(
                List.of(), List.of(), List.of(), List.of(), List.of(link), List.of()));

        byte[] bytes = export.allTasks();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var row = book.getSheet("Tasks").getRow(3);
            assertThat(row.getCell(1).getStringCellValue()).isEqualTo("Rotate keys");
            assertThat(row.getCell(9).getStringCellValue()).isEqualTo("Rotated all service tokens");
            assertThat(row.getCell(10).getStringCellValue()).isEqualTo("Runbook: https://example.com/runbook");
            assertThat(row.getCell(10).getHyperlink().getType()).isEqualTo(HyperlinkType.URL);
            assertThat(row.getCell(10).getHyperlink().getAddress()).isEqualTo("https://example.com/runbook");
        }
    }

    @Test
    void linksMultipleInlineUrlsToFirstUrlWhenReferenceLinksSheetIsAbsent() throws Exception {
        var data = mock(TaskExportData.class);
        var export = new TaskExcelExport(data);

        var category = new Category();
        category.setId(3L);
        category.setName("Product");
        category.setColor("#0EA5E9");

        var task = new Task();
        task.setId(30L);
        task.setName("Draft spec");
        task.setDescription("See https://docs.example.com/a and https://docs.example.com/b");
        task.setCategory(category);
        task.setPriority(Priority.LOW);
        task.setStatus(TaskStatus.IN_PROGRESS);

        when(data.task(30L)).thenReturn(List.of(task));
        when(data.details(30L)).thenReturn(new TaskExportData.Details(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));

        byte[] bytes = export.task(30L);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(book.getSheet("Reference Links")).isNull();
            var linkCell = book.getSheet("Tasks").getRow(3).getCell(10);
            assertThat(linkCell.getStringCellValue()).contains("https://docs.example.com/a");
            assertThat(linkCell.getStringCellValue()).contains("https://docs.example.com/b");
            assertThat(linkCell.getHyperlink().getType()).isEqualTo(HyperlinkType.URL);
            assertThat(linkCell.getHyperlink().getAddress()).isEqualTo("https://docs.example.com/a");
        }
    }

    @Test
    void handlesEmptyExportWithValidTasksTable() throws Exception {
        var data = mock(TaskExportData.class);
        var export = new TaskExcelExport(data);
        when(data.allTasks()).thenReturn(List.of());

        byte[] bytes = export.allTasks();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(1);
            var sheet = book.getSheet("Tasks");
            assertThat((Object) sheet.getRow(3)).isNotNull();
            assertThat(sheet.getTables()).hasSize(1);
            assertThat(sheet.getTables().get(0).getCTTable().getAutoFilter().getRef()).isEqualTo("A3:X4");
        }
    }

    @Test
    void sortsAllTasksActiveFirstThenNewestDateThenBoardPosition() {
        var taskRepo = mock(TaskRepository.class);
        var exportData = new TaskExportData(
                mock(TaskService.class),
                taskRepo,
                mock(ProgressService.class),
                mock(TaskActivityRepository.class),
                mock(AttachmentRepository.class),
                mock(ReferenceLinkRepository.class)
        );

        var archivedNewest = new Task();
        archivedNewest.setId(1L);
        archivedNewest.setPlannedDate(LocalDate.of(2026, 12, 6));
        archivedNewest.setArchived(true);

        var activeOlder = new Task();
        activeOlder.setId(2L);
        activeOlder.setPlannedDate(LocalDate.of(2026, 12, 4));

        var activeNewerPos2 = new Task();
        activeNewerPos2.setId(3L);
        activeNewerPos2.setPlannedDate(LocalDate.of(2026, 12, 5));
        activeNewerPos2.setBoardPosition(2);

        var activeNewerPos1 = new Task();
        activeNewerPos1.setId(4L);
        activeNewerPos1.setPlannedDate(LocalDate.of(2026, 12, 5));
        activeNewerPos1.setBoardPosition(1);

        var activeNewerNoPos = new Task();
        activeNewerNoPos.setId(5L);
        activeNewerNoPos.setPlannedDate(LocalDate.of(2026, 12, 5));

        when(taskRepo.findAll(Sort.by("id"))).thenReturn(
                List.of(archivedNewest, activeOlder, activeNewerPos2, activeNewerPos1, activeNewerNoPos));

        assertThat(exportData.allTasks()).containsExactly(
                activeNewerPos1, activeNewerPos2, activeNewerNoPos, activeOlder, archivedNewest);
    }

    @Test
    void usesDarkContrastTextForLightCategoryColorSwatch() throws Exception {
        var data = mock(TaskExportData.class);
        var export = new TaskExcelExport(data);

        var category = new Category();
        category.setId(9L);
        category.setName("Planning");
        category.setColor("#FACC15");

        var task = new Task();
        task.setId(40L);
        task.setName("Quarterly review");
        task.setCategory(category);
        task.setPriority(Priority.MEDIUM);
        task.setStatus(TaskStatus.YET_TO_START);

        when(data.task(40L)).thenReturn(List.of(task));
        when(data.details(40L)).thenReturn(new TaskExportData.Details(
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));

        byte[] bytes = export.task(40L);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var row = book.getSheet("Tasks").getRow(3);
            assertThat(row.getCell(8).getCellStyle().getFont().getXSSFColor().getARGBHex()).isEqualTo("FF1E293B");
            assertThat(row.getCell(22).getCellStyle().getFillForegroundXSSFColor().getARGBHex()).isEqualTo("FFFACC15");
            assertThat(row.getCell(22).getCellStyle().getFont().getXSSFColor().getARGBHex()).isEqualTo("FF0F172A");
        }
    }
}
