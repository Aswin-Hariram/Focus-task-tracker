package com.productivity.task.service;

import com.productivity.framework.port.TaskAttachmentExportPort.LinkItem;
import com.productivity.framework.port.TaskProgressExportPort.ProgressItem;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.PageMargin;
import org.apache.poi.ss.usermodel.PatternFormatting;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFTableStyleInfo;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class TaskExcelExport {
    private static final int HEADER_ROW = 2;
    private static final int FIRST_DATA_ROW = HEADER_ROW + 1;
    private static final Pattern INLINE_URL = Pattern.compile("https?://[^\\s<>()\\[\\]\"']+");
    private static final Set<String> AUTO_STATUS_NOTES = Set.of(
            "Moved to In Progress",
            "Moved to Yet to start",
            "Moved to In progress",
            "Moved to Completed",
            "Moved to Blocked/Closed",
            "Yet to apply",
            "Completed",
            "Blocked/Closed",
            "Progress update logged"
    );
    private final TaskExportData data;

    TaskExcelExport(TaskExportData data) {
        this.data = data;
    }

    public byte[] task(Long id) throws IOException {
        return export(data.task(id));
    }

    public byte[] allTasks() throws IOException {
        return export(data.allTasks());
    }

    public byte[] completed(String query, Long category, LocalDate from, LocalDate to) throws IOException {
        return export(data.completed(query, category, from, to));
    }

    private byte[] export(List<Task> records) throws IOException {
        try (var book = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var styles = new Styles(book);
            var tasks = new Sheet(book, styles, "Tasks", 2,
                    col("Date", 17), col("Task", 35), col("Description", 52), col("Status", 21),
                    col("Due Date", 17), col("Priority", 14), col("Time Spent", 17),
                    col("Task Completed Date", 23), col("Category", 24), col("Completion Note", 44),
                    col("Reference Link", 65), col("Iteration", 12), col("Archived", 12), col("Task ID", 14), col("Created At", 23),
                    col("Last Updated", 23), col("Board Position", 18), col("Timer Status", 17),
                    col("Timer Started", 23), col("Timer Session Started", 24), col("Current Session", 20),
                    col("Category ID", 16), col("Category Color", 18), col("Category Archived", 21));
            var progress = new Sheet(book, styles, "Progress Updates", 2,
                    col("Task ID", 14), col("Task", 35), col("Progress ID", 16), col("Iteration", 12),
                    col("Progress Date", 23), col("Progress Note", 60), col("Reminder", 42),
                    col("Created At", 23), col("Last Updated", 23));
            var timeline = new Sheet(book, styles, "Timeline", 2,
                    col("Task ID", 14), col("Task", 35), col("Event ID", 14), col("Event Date", 23),
                    col("Event", 32), col("Status", 21), col("Previous Status", 21), col("Note", 52),
                    col("Progress ID", 16), col("Category", 24), col("Category ID", 16), col("Category Color", 18));
            var iterations = new Sheet(book, styles, "Iterations", 2,
                    col("Task ID", 14), col("Task", 35), col("Iteration", 12), col("Started At", 23),
                    col("Completed At", 23), col("Completion Note", 52), col("Created At", 23), col("Last Updated", 23),
                    col("Task Notes", 52), col("Planned Date", 17), col("Deadline", 17));
            var timeLogs = new Sheet(book, styles, "Time Logs", 2,
                    col("Task ID", 14), col("Task", 35), col("Time Log ID", 16), col("Started At", 23),
                    col("Ended At", 23), col("Time Spent", 16), col("Note", 52), col("Created At", 23), col("Last Updated", 23));
            var daily = new Sheet(book, styles, "Daily Time", 2,
                    col("Task ID", 14), col("Task", 35), col("Time Log ID", 16), col("Date", 17), col("Time Spent", 16));
            var links = new Sheet(book, styles, "Reference Links", 2,
                    col("Task ID", 14), col("Task", 35), col("Link ID", 12), col("Progress ID", 16),
                    col("Label", 32), col("URL", 65), col("Created At", 23), col("Last Updated", 23),
                    col("Iteration", 12));
            var files = new Sheet(book, styles, "Attachments", 2,
                    col("Task ID", 14), col("Task", 35), col("File ID", 12), col("Progress ID", 16),
                    col("Filename", 42), col("File Type", 32), col("Size (bytes)", 17), col("Download Path", 42),
                    col("Created At", 23), col("Last Updated", 23), col("Iteration", 12));

            Map<Long, TaskExportData.Details> batchedDetails = records.isEmpty()
                    ? Map.of()
                    : data.detailsByTaskIds(records.stream().map(Task::getId).toList());
            for (Task task : records) {
                String id = id(task.getId());
                var category = task.getCategory();
                var details = batchedDetails.get(task.getId());
                if (details == null) {
                    details = data.details(task.getId());
                }
                String name = taskTitle(task, details);
                int firstLinkRow = details.links().isEmpty() ? -1 : links.nextRowNumber();
                tasks.add(task.getPlannedDate(), name, task.getDescription(), task.getStatus().getLabel(), task.getDeadline(),
                        task.getPriority().getLabel(), Duration.ofSeconds(task.getTotalTimeSpentSeconds()),
                        task.getCompletedAt(), new CategoryCell(category.getName(), category.getColor()), combinedNotes(task, details),
                        referenceLinks(task, details, firstLinkRow), task.getIteration(),
                        task.isArchived(), id, task.getCreatedAt(), task.getUpdatedAt(), task.getBoardPosition(),
                        task.getTimerStatus().name(), task.getTimerStartedAt(), task.getTimerSessionStartedAt(),
                        Duration.ofSeconds(task.getTimerAccumulatedSeconds()), id(category.getId()),
                        new ColorCell(category.getColor()), category.isArchived());
                for (var value : details.progress()) {
                    progress.add(id, name, id(value.id()), value.iteration(), value.recordedAt(),
                            value.description(), value.reminder(), value.createdAt(), value.updatedAt());
                }
                for (var value : details.events()) {
                    timeline.add(id, value.getTaskName(), id(value.getId()), value.getOccurredAt(), value.getSummary(),
                            status(value.getStatus()), status(value.getPreviousStatus()), value.getNote(),
                            id(value.getProgressUpdateId()), new CategoryCell(value.getCategoryName(), value.getCategoryColor()),
                            id(value.getCategoryId()), new ColorCell(value.getCategoryColor()));
                }
                for (var value : details.iterations()) {
                    iterations.add(id, name, value.getIterationNumber(), value.getStartedAt(), value.getCompletedAt(),
                            value.getCompletionNote(), value.getCreatedAt(), value.getUpdatedAt(),
                            value.getTaskNotes(), value.getPlannedDate(), value.getDeadline());
                }
                for (var value : details.timeLogs()) {
                    timeLogs.add(id, name, id(value.getId()), value.getStartedAt(), value.getEndedAt(),
                            Duration.ofSeconds(value.getDurationSeconds()), value.getNote(), value.getCreatedAt(), value.getUpdatedAt());
                    addDaily(daily, id, name, id(value.getId()), value.getDailySeconds());
                }
                addDaily(daily, id, name, null, task.getTimerDailySeconds());
                for (var value : details.links()) {
                    links.add(id, name, id(value.id()), id(value.progressUpdateId()), value.label(),
                            new WebLink(value.url(), value.url()), value.createdAt(), value.updatedAt(),
                            value.iterationNumber());
                }
                for (var value : details.attachments()) {
                    files.add(id, name, id(value.id()), id(value.progressUpdateId()), value.originalName(),
                            value.contentType(), value.sizeBytes(), "/tasks/" + id + "/attachments/" + value.id(),
                            value.createdAt(), value.updatedAt(), value.iterationNumber());
                }
            }

            tasks.taskControls();
            tasks.finish();
            for (Sheet detail : List.of(progress, timeline, iterations, timeLogs, daily, links, files)) {
                if (detail.hasData()) detail.finish();
                else book.removeSheetAt(book.getSheetIndex(detail.sheet));
            }
            book.write(output);
            return output.toByteArray();
        }
    }

    private static String taskTitle(Task task, TaskExportData.Details details) {
        String name = Objects.toString(task.getName(), "");
        boolean reopened = task.getIteration() > 1 || details.iterations().size() > 1;
        return reopened ? name + " (reopened)" : name;
    }

    private static String combinedNotes(Task task, TaskExportData.Details details) {
        Map<Long, ProgressItem> updatesById = new LinkedHashMap<>();
        for (ProgressItem update : details.progress()) {
            if (update.id() != null) {
                updatesById.put(update.id(), update);
            }
        }

        List<TaskActivity> events = TaskActivity.deduplicate(details.events()).stream()
                .filter(event -> event.getAction() != TaskActivity.Action.DELETED)
                .sorted(Comparator.comparing(TaskActivity::getOccurredAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(event -> event.getId() == null ? 0L : event.getId()))
                .toList();

        List<NoteItem> items = new ArrayList<>();
        Set<Long> seenUpdateIds = new LinkedHashSet<>();
        Set<String> seenTexts = new LinkedHashSet<>();

        for (TaskActivity event : events) {
            String context = activityContext(event);
            Long updateId = event.getProgressUpdateId();
            ProgressItem update = updateId == null ? null : updatesById.get(updateId);
            if (update != null) {
                seenUpdateIds.add(updateId);
            }

            List<String> parts = new ArrayList<>();
            addUniqueNotePart(parts, seenTexts, event.getNote(), false);
            if (update != null) {
                addUniqueNotePart(parts, seenTexts, update.description(), true);
                String reminder = cleanText(update.reminder());
                if (reminder != null && seenTexts.add("reminder:" + reminder)) {
                    parts.add("Reminder: " + reminder);
                }
            }
            if (!parts.isEmpty()) {
                items.add(new NoteItem(context, String.join(" | ", parts)));
            }
        }

        List<ProgressItem> standaloneUpdates = details.progress().stream()
                .filter(update -> update.id() == null || !seenUpdateIds.contains(update.id()))
                .sorted(Comparator.comparing(ProgressItem::recordedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(update -> update.id() == null ? 0L : update.id()))
                .toList();
        for (ProgressItem update : standaloneUpdates) {
            List<String> parts = new ArrayList<>();
            addUniqueNotePart(parts, seenTexts, update.description(), true);
            String reminder = cleanText(update.reminder());
            if (reminder != null && seenTexts.add("reminder:" + reminder)) {
                parts.add("Reminder: " + reminder);
            }
            if (!parts.isEmpty()) {
                String context = update.iteration() > 1
                        ? "Iteration " + update.iteration() + " update"
                        : "Progress update";
                items.add(new NoteItem(context, String.join(" | ", parts)));
            }
        }

        List<TaskIteration> sortedIterations = details.iterations().stream()
                .sorted(Comparator.comparingInt(TaskIteration::getIterationNumber))
                .toList();
        for (TaskIteration iteration : sortedIterations) {
            if (iteration.getIterationNumber() < task.getIteration()) {
                String taskNotes = cleanText(iteration.getTaskNotes());
                if (taskNotes != null && seenTexts.add(taskNotes)) {
                    items.add(new NoteItem("Iteration " + iteration.getIterationNumber() + " · Notes", taskNotes));
                }
            }
            String note = cleanText(iteration.getCompletionNote());
            if (note != null && seenTexts.add(note)) {
                items.add(new NoteItem("Iteration " + iteration.getIterationNumber() + " · Completed", note));
            }
        }

        String taskCompletionNote = cleanText(task.getCompletionNote());
        if (taskCompletionNote != null && seenTexts.add(taskCompletionNote)) {
            items.add(new NoteItem("Completed", taskCompletionNote));
        }

        List<TaskTimeLog> sortedLogs = details.timeLogs().stream()
                .sorted(Comparator.comparing(TaskTimeLog::getStartedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        for (TaskTimeLog log : sortedLogs) {
            String note = cleanText(log.getNote());
            if (note != null && seenTexts.add(note)) {
                items.add(new NoteItem("Work session", note));
            }
        }

        if (items.isEmpty()) {
            return null;
        }
        if (items.size() == 1 && "Completed".equals(items.get(0).context())
                && taskCompletionNote != null && taskCompletionNote.equals(items.get(0).text())) {
            return clampCellText(taskCompletionNote, " (see Progress Updates / Timeline sheets)");
        }
        String combined = items.stream()
                .map(item -> "[" + item.context() + "] " + item.text())
                .collect(Collectors.joining("\n"));
        return clampCellText(combined, "\n... (see Progress Updates / Timeline sheets)");
    }

    private static Object referenceLinks(Task task, TaskExportData.Details details, int firstLinkRow) {
        Map<Long, String> updateContexts = updateContextMap(details);
        Map<String, LinkEntry> uniqueLinks = new LinkedHashMap<>();

        List<LinkItem> sortedLinks = details.links().stream()
                .sorted(Comparator.comparing(LinkItem::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(link -> link.id() == null ? 0L : link.id()))
                .toList();
        for (LinkItem link : sortedLinks) {
            String url = cleanText(link.url());
            if (url == null) continue;
            String context = link.progressUpdateId() == null
                    ? (link.iterationNumber() != null ? "Iteration " + link.iterationNumber() : null)
                    : updateContexts.getOrDefault(link.progressUpdateId(), "Progress update");
            String label = cleanText(link.label());
            if (url.equals(label)) label = null;
            uniqueLinks.putIfAbsent(Objects.toString(context, "") + "\0" + url, new LinkEntry(context, label, url));
        }

        collectInlineLinks(uniqueLinks, null, task.getDescription());
        collectInlineLinks(uniqueLinks, "Completed", task.getCompletionNote());
        collectInlineLinks(uniqueLinks, "Work session", task.getTimerSessionNote());
        for (TaskActivity event : TaskActivity.deduplicate(details.events())) {
            if (event.getAction() != TaskActivity.Action.DELETED) {
                collectInlineLinks(uniqueLinks, activityContext(event), event.getNote());
            }
        }
        for (ProgressItem update : details.progress()) {
            String context = update.id() == null ? "Progress update"
                    : updateContexts.getOrDefault(update.id(), "Progress update");
            collectInlineLinks(uniqueLinks, context, update.description());
            collectInlineLinks(uniqueLinks, context, update.reminder());
        }
        for (TaskIteration iteration : details.iterations()) {
            if (iteration.getIterationNumber() < task.getIteration()) {
                collectInlineLinks(uniqueLinks, "Iteration " + iteration.getIterationNumber(),
                        iteration.getTaskNotes());
            }
            collectInlineLinks(uniqueLinks, "Iteration " + iteration.getIterationNumber() + " · Completed",
                    iteration.getCompletionNote());
        }
        for (TaskTimeLog log : details.timeLogs()) {
            collectInlineLinks(uniqueLinks, "Work session", log.getNote());
        }

        if (uniqueLinks.isEmpty()) {
            return "";
        }
        if (uniqueLinks.size() == 1) {
            LinkEntry entry = uniqueLinks.values().iterator().next();
            String display = entry.label() != null && !entry.label().isBlank()
                    ? entry.label() + ": " + entry.url()
                    : entry.url();
            return new WebLink(display, entry.url());
        }
        String combined = uniqueLinks.values().stream()
                .map(LinkEntry::format)
                .collect(Collectors.joining("\n"));
        String display = combined.length() <= SpreadsheetVersion.EXCEL2007.getMaxTextLength()
                ? combined : "See Reference Links sheet (" + uniqueLinks.size() + " links)";
        if (firstLinkRow > 0) {
            return new SheetLink(display, "'Reference Links'!A" + firstLinkRow);
        }
        String firstClickable = uniqueLinks.values().stream()
                .map(LinkEntry::url)
                .filter(WebLink::isClickableUrl)
                .findFirst()
                .orElse(null);
        return firstClickable != null ? new WebLink(display, firstClickable) : display;
    }

    private static Map<Long, String> updateContextMap(TaskExportData.Details details) {
        Map<Long, String> contexts = new HashMap<>();
        for (TaskActivity event : TaskActivity.deduplicate(details.events())) {
            if (event.getProgressUpdateId() != null && event.getAction() != TaskActivity.Action.DELETED) {
                contexts.putIfAbsent(event.getProgressUpdateId(), activityContext(event));
            }
        }
        for (ProgressItem update : details.progress()) {
            if (update.id() != null) {
                contexts.putIfAbsent(update.id(),
                        update.iteration() > 1 ? "Iteration " + update.iteration() + " update" : "Progress update");
            }
        }
        return contexts;
    }

    private static String activityContext(TaskActivity event) {
        if (event.getStatus() != null) {
            return event.getStatus().getLabel();
        }
        return event.getSummary();
    }

    private static void addUniqueNotePart(List<String> parts, Set<String> seenTexts, String raw, boolean skipAutoPlaceholder) {
        String text = cleanText(raw);
        if (text == null) return;
        if (skipAutoPlaceholder && AUTO_STATUS_NOTES.contains(text)) return;
        if (seenTexts.add(text)) {
            parts.add(text);
        }
    }

    private static void collectInlineLinks(Map<String, LinkEntry> uniqueLinks, String context, String text) {
        if (text == null || text.isBlank()) return;
        Matcher matcher = INLINE_URL.matcher(text);
        while (matcher.find()) {
            String url = trimTrailingPunctuation(matcher.group());
            if (!url.isEmpty()) {
                uniqueLinks.putIfAbsent(Objects.toString(context, "") + "\0" + url, new LinkEntry(context, null, url));
            }
        }
    }

    private static String trimTrailingPunctuation(String url) {
        int end = url.length();
        while (end > 0 && ".,;:!?".indexOf(url.charAt(end - 1)) >= 0) {
            end--;
        }
        return url.substring(0, end);
    }

    private static String cleanText(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String clampCellText(String value, String suffix) {
        int max = SpreadsheetVersion.EXCEL2007.getMaxTextLength();
        if (value.length() <= max) return value;
        int cut = Math.max(0, max - suffix.length());
        return value.substring(0, cut) + suffix;
    }

    private record NoteItem(String context, String text) {}

    private record LinkEntry(String context, String label, String url) {
        String format() {
            StringBuilder sb = new StringBuilder();
            if (context != null && !context.isBlank()) {
                sb.append('[').append(context).append("] ");
            }
            if (label != null && !label.isBlank()) {
                sb.append(label).append(": ");
            }
            sb.append(url);
            return sb.toString();
        }
    }

    private static void addDaily(Sheet sheet, String taskId, String taskName, String logId, Map<LocalDate, Long> totals) {
        if (totals == null) return;
        new TreeMap<>(totals).forEach((date, seconds) -> sheet.add(taskId, taskName, logId, date, Duration.ofSeconds(seconds)));
    }

    private static XSSFColor rgb(int value) {
        return new XSSFColor(new byte[]{(byte) (value >> 16), (byte) (value >> 8), (byte) value});
    }

    private static Integer parseHexColor(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.length() != 6) return null;
        try {
            return Integer.parseInt(trimmed, 16);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static int tintWithWhite(int rgb, double weight) {
        int r = (int) Math.round(((rgb >> 16) & 0xFF) * weight + 255 * (1.0 - weight));
        int g = (int) Math.round(((rgb >> 8) & 0xFF) * weight + 255 * (1.0 - weight));
        int b = (int) Math.round((rgb & 0xFF) * weight + 255 * (1.0 - weight));
        return (r << 16) | (g << 8) | b;
    }

    private static int darken(int rgb, double factor) {
        int r = (int) Math.round(((rgb >> 16) & 0xFF) * factor);
        int g = (int) Math.round(((rgb >> 8) & 0xFF) * factor);
        int b = (int) Math.round((rgb & 0xFF) * factor);
        return (r << 16) | (g << 8) | b;
    }

    private static boolean isLightColor(int rgb) {
        double r = ((rgb >> 16) & 0xFF) / 255.0;
        double g = ((rgb >> 8) & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        return (0.2126 * r + 0.7152 * g + 0.0722 * b) > 0.62;
    }

    private static String id(Long value) {
        return Objects.toString(value, null);
    }

    private static String status(TaskStatus value) {
        return value == null ? null : value.getLabel();
    }

    private static Column col(String label, int width) {
        return new Column(label, width);
    }

    private record Column(String label, int width) {}

    private record WebLink(String text, String url) {
        boolean isClickable() {
            return isClickableUrl(url);
        }

        static boolean isClickableUrl(String value) {
            if (value == null || value.isBlank()) return false;
            try {
                URI parsed = URI.create(value);
                return parsed.getHost() != null && ("http".equalsIgnoreCase(parsed.getScheme()) || "https".equalsIgnoreCase(parsed.getScheme()));
            } catch (IllegalArgumentException ex) {
                return false;
            }
        }
    }

    private record SheetLink(String text, String target) {}

    private record CategoryCell(String name, String color) {}

    private record ColorCell(String hex) {}

    private static class Sheet {
        private final XSSFSheet sheet;
        private final Styles styles;
        private final Column[] columns;
        private int nextRow = FIRST_DATA_ROW;

        Sheet(XSSFWorkbook book, Styles styles, String title, int frozenColumns, Column... columns) {
            this.sheet = book.createSheet(title);
            this.styles = styles;
            this.columns = columns;
            sheet.setDisplayGridlines(false);
            sheet.createFreezePane(frozenColumns, FIRST_DATA_ROW);
            sheet.setTabColor(rgb(0x1C3852));
            var titleRow = sheet.createRow(0);
            titleRow.setHeightInPoints(27);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue(title);
            titleCell.setCellStyle(styles.title);
            var header = sheet.createRow(HEADER_ROW);
            header.setHeightInPoints(24);
            for (int i = 0; i < columns.length; i++) {
                sheet.setColumnWidth(i, columns[i].width() * 256);
                var cell = header.createCell(i);
                cell.setCellValue(columns[i].label());
                cell.setCellStyle(styles.header);
            }
        }

        void add(Object... values) {
            if (values.length != columns.length) throw new IllegalArgumentException("Values must match the worksheet columns");
            var row = sheet.createRow(nextRow++);
            boolean banded = (row.getRowNum() - FIRST_DATA_ROW) % 2 == 1;
            int lines = 1;
            for (int i = 0; i < values.length; i++) {
                Cell cell = row.createCell(i);
                Object value = values[i];
                if (value instanceof LocalDate date) {
                    cell.setCellValue(date);
                    cell.setCellStyle(styles.date.forRow(banded));
                } else if (value instanceof LocalDateTime dateTime) {
                    cell.setCellValue(dateTime);
                    cell.setCellStyle(styles.dateTime.forRow(banded));
                } else if (value instanceof Duration duration) {
                    cell.setCellValue(duration.toSeconds() / 86_400.0);
                    cell.setCellStyle(styles.duration.forRow(banded));
                } else if (value instanceof Number number) {
                    cell.setCellValue(number.doubleValue());
                    cell.setCellStyle(styles.numeric.forRow(banded));
                } else if (value instanceof Boolean flag) {
                    cell.setCellValue(flag);
                    cell.setCellStyle(styles.text.forRow(banded));
                } else {
                    String text = value instanceof WebLink link ? link.text()
                            : value instanceof SheetLink link ? link.text()
                            : value instanceof CategoryCell categoryCell ? Objects.toString(categoryCell.name(), "")
                            : value instanceof ColorCell colorCell ? Objects.toString(colorCell.hex(), "")
                            : Objects.toString(value, "");
                    if (!text.isEmpty()) cell.setCellValue(text);
                    if (value instanceof WebLink link && link.isClickable()) {
                        var hyperlink = sheet.getWorkbook().getCreationHelper().createHyperlink(HyperlinkType.URL);
                        hyperlink.setAddress(link.url());
                        cell.setHyperlink(hyperlink);
                        cell.setCellStyle(styles.link.forRow(banded));
                    } else if (value instanceof SheetLink link) {
                        var hyperlink = sheet.getWorkbook().getCreationHelper().createHyperlink(HyperlinkType.DOCUMENT);
                        hyperlink.setAddress(link.target());
                        cell.setHyperlink(hyperlink);
                        cell.setCellStyle(styles.link.forRow(banded));
                    } else if (value instanceof CategoryCell categoryCell) {
                        cell.setCellStyle(styles.categoryTint(categoryCell.color(), banded));
                    } else if (value instanceof ColorCell colorCell) {
                        cell.setCellStyle(styles.colorSwatch(colorCell.hex(), banded));
                    } else {
                        cell.setCellStyle(styles.text.forRow(banded));
                    }
                    int available = Math.max(1, columns[i].width() - 6);
                    int textLines = text.lines().mapToInt(line -> Math.max(1, (line.length() + available - 1) / available)).sum();
                    lines = Math.max(lines, textLines);
                }
            }
            row.setHeightInPoints(Math.min(405, Math.max(21, lines * 14 + 7)));
        }

        boolean hasData() {
            return nextRow > FIRST_DATA_ROW;
        }

        int nextRowNumber() {
            return nextRow + 1;
        }

        void finish() {
            if (!hasData()) {
                sheet.createRow(FIRST_DATA_ROW);
            }
            int lastRow = Math.max(FIRST_DATA_ROW, nextRow - 1);
            var area = new AreaReference(
                    new CellReference(HEADER_ROW, 0),
                    new CellReference(lastRow, columns.length - 1),
                    SpreadsheetVersion.EXCEL2007);
            XSSFTable table = sheet.createTable(area);
            String tableName = sheet.getSheetName().replaceAll("[^A-Za-z0-9]", "") + "Table";
            table.setName(tableName);
            table.setDisplayName(tableName);
            table.updateHeaders();
            table.getCTTable().addNewAutoFilter().setRef(area.formatAsString());
            if (!table.getCTTable().isSetTableStyleInfo()) {
                table.getCTTable().addNewTableStyleInfo();
            }
            var style = (XSSFTableStyleInfo) table.getStyle();
            style.setName("TableStyleMedium2");
            style.setShowRowStripes(true);
            style.setShowColumnStripes(false);
            style.setFirstColumn(false);
            style.setLastColumn(false);

            sheet.setRepeatingRows(CellRangeAddress.valueOf((HEADER_ROW + 1) + ":" + (HEADER_ROW + 1)));
            sheet.setFitToPage(true);
            sheet.setAutobreaks(true);
            var print = sheet.getPrintSetup();
            print.setLandscape(true);
            print.setFitWidth((short) 1);
            print.setFitHeight((short) 0);
            sheet.setMargin(PageMargin.LEFT, 0.35);
            sheet.setMargin(PageMargin.RIGHT, 0.35);
            sheet.setMargin(PageMargin.TOP, 0.5);
            sheet.setMargin(PageMargin.BOTTOM, 0.5);
        }

        void taskControls() {
            int lastRow = Math.max(FIRST_DATA_ROW, nextRow - 1);
            var statuses = Arrays.stream(TaskStatus.values()).map(TaskStatus::getLabel).toArray(String[]::new);
            var priorities = Arrays.stream(Priority.values()).map(Priority::getLabel).toArray(String[]::new);
            dropdown(3, lastRow, statuses);
            dropdown(5, lastRow, priorities);
            color(3, lastRow, "$D4=\"Completed\"", 0xDDF4E7);
            color(3, lastRow, "$D4=\"In progress\"", 0xDEECFF);
            color(3, lastRow, "$D4=\"Blocked/Closed\"", 0xFCE4E6);
            color(5, lastRow, "$F4=\"High\"", 0xFEE2E2, 0xB91C1C, true);
            color(5, lastRow, "$F4=\"Medium\"", 0xFEF3C7, 0xB45309, true);
            color(5, lastRow, "$F4=\"Low\"", 0xF1F5F9, 0x475569, false);
            color(4, lastRow, "AND(ISNUMBER($E4),$E4<TODAY(),$D4<>\"Completed\",$D4<>\"Blocked/Closed\",$M4<>TRUE)", 0xFCE4E6);
        }

        private void dropdown(int column, int lastRow, String[] values) {
            var helper = sheet.getDataValidationHelper();
            var rule = helper.createValidation(helper.createExplicitListConstraint(values),
                    new CellRangeAddressList(FIRST_DATA_ROW, lastRow, column, column));
            rule.setSuppressDropDownArrow(false);
            rule.setShowErrorBox(true);
            rule.createErrorBox("Choose a list value", "Select one of the available options.");
            sheet.addValidationData(rule);
        }

        private void color(int column, int lastRow, String formula, int fill) {
            color(column, lastRow, formula, fill, null, false);
        }

        private void color(int column, int lastRow, String formula, int fill, Integer textColor, boolean bold) {
            var formatting = sheet.getSheetConditionalFormatting();
            var rule = formatting.createConditionalFormattingRule(formula);
            var pattern = rule.createPatternFormatting();
            pattern.setFillBackgroundColor(rgb(fill));
            pattern.setFillForegroundColor(rgb(fill));
            pattern.setFillPattern(PatternFormatting.SOLID_FOREGROUND);
            if (textColor != null || bold) {
                var font = rule.createFontFormatting();
                if (textColor != null) {
                    font.setFontColor(rgb(textColor));
                }
                if (bold) {
                    font.setFontStyle(false, true);
                }
            }
            formatting.addConditionalFormatting(new CellRangeAddress[]{
                    new CellRangeAddress(FIRST_DATA_ROW, lastRow, column, column)}, rule);
        }
    }

    private static class Styles {
        final XSSFWorkbook book;
        final XSSFCellStyle title;
        final XSSFCellStyle header;
        final RowStyles text;
        final RowStyles date;
        final RowStyles dateTime;
        final RowStyles duration;
        final RowStyles numeric;
        final RowStyles link;
        private final Map<Integer, XSSFCellStyle> categoryStyles = new HashMap<>();
        private final Map<Integer, XSSFCellStyle> swatchStyles = new HashMap<>();

        Styles(XSSFWorkbook book) {
            this.book = book;
            var normal = font(book, 10, false, 30, 43, 59);
            title = book.createCellStyle();
            title.setFont(font(book, 16, true, 28, 56, 82));
            title.setVerticalAlignment(VerticalAlignment.CENTER);
            header = book.createCellStyle();
            header.setFont(font(book, 10, true, 255, 255, 255));
            header.setFillForegroundColor(rgb(0x1C3852));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setAlignment(HorizontalAlignment.CENTER);
            header.setVerticalAlignment(VerticalAlignment.CENTER);
            header.setBorderBottom(BorderStyle.THIN);
            header.setBottomBorderColor(rgb(0x0F2438));
            header.setBorderRight(BorderStyle.THIN);
            header.setRightBorderColor(rgb(0x2E4F6E));
            text = pair(book, normal, null, true);
            date = pair(book, normal, "dd mmm yyyy", false);
            dateTime = pair(book, normal, "dd mmm yyyy hh:mm", false);
            duration = pair(book, normal, "[h]:mm:ss", false);
            numeric = pair(book, normal, "#,##0", false);
            var hyperlink = font(book, 10, false, 27, 85, 151);
            hyperlink.setUnderline(Font.U_SINGLE);
            link = pair(book, hyperlink, null, true);
        }

        XSSFCellStyle categoryTint(String hex, boolean banded) {
            Integer parsed = parseHexColor(hex);
            if (parsed == null) return text.forRow(banded);
            return categoryStyles.computeIfAbsent(parsed, colorRgb -> {
                int fillRgb = tintWithWhite(colorRgb, 0.14);
                int textRgb = isLightColor(colorRgb) ? 0x1E293B : darken(colorRgb, 0.55);
                if (isLightColor(textRgb)) textRgb = 0x1E293B;
                var style = book.createCellStyle();
                style.cloneStyleFrom(text.plain());
                style.setFont(font(book, 10, true, (textRgb >> 16) & 0xFF, (textRgb >> 8) & 0xFF, textRgb & 0xFF));
                style.setFillForegroundColor(rgb(fillRgb));
                style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
                return style;
            });
        }

        XSSFCellStyle colorSwatch(String hex, boolean banded) {
            Integer parsed = parseHexColor(hex);
            if (parsed == null) return text.forRow(banded);
            return swatchStyles.computeIfAbsent(parsed, colorRgb -> {
                int textRgb = isLightColor(colorRgb) ? 0x0F172A : 0xFFFFFF;
                var style = book.createCellStyle();
                style.cloneStyleFrom(text.plain());
                style.setAlignment(HorizontalAlignment.CENTER);
                style.setIndention((short) 0);
                style.setFont(font(book, 10, true, (textRgb >> 16) & 0xFF, (textRgb >> 8) & 0xFF, textRgb & 0xFF));
                style.setFillForegroundColor(rgb(colorRgb));
                style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
                return style;
            });
        }

        private static org.apache.poi.xssf.usermodel.XSSFFont font(XSSFWorkbook book, int size, boolean bold,
                                                                  int red, int green, int blue) {
            var font = book.createFont();
            font.setFontName("Inter");
            font.setFontHeightInPoints((short) size);
            font.setBold(bold);
            font.setColor(new XSSFColor(new byte[]{(byte) red, (byte) green, (byte) blue}));
            return font;
        }

        private static RowStyles pair(XSSFWorkbook book, Font font, String format, boolean wrap) {
            var plain = book.createCellStyle();
            plain.setFont(font);
            plain.setVerticalAlignment(VerticalAlignment.TOP);
            plain.setWrapText(wrap);
            if (wrap) plain.setIndention((short) 1);
            if (format != null) plain.setDataFormat(book.createDataFormat().getFormat(format));
            plain.setBorderBottom(BorderStyle.THIN);
            plain.setBottomBorderColor(rgb(0xE2E8F0));
            plain.setBorderRight(BorderStyle.THIN);
            plain.setRightBorderColor(rgb(0xE8EEF5));
            var banded = book.createCellStyle();
            banded.cloneStyleFrom(plain);
            banded.setFillForegroundColor(rgb(0xF1F6FB));
            banded.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            return new RowStyles(plain, banded);
        }
    }

    private record RowStyles(XSSFCellStyle plain, XSSFCellStyle banded) {
        XSSFCellStyle forRow(boolean useBand) {
            return useBand ? banded : plain;
        }
    }
}
