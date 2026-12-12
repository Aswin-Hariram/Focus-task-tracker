package com.productivity.analytics.controller;

import com.productivity.analytics.service.AnalyticsService;
import com.productivity.analytics.service.ActivityAnalyticsService;
import com.productivity.analytics.service.LeaveWorkView;
import com.productivity.core.port.ExportArchivePort;
import com.productivity.leavework.LeaveWorkAnalytics;
import com.productivity.framework.port.TaskSpreadsheetPort;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@ConditionalOnProperty(name = "focus.modules.analytics", havingValue = "true", matchIfMissing = true)
public class AnalyticsController {
    private static final Logger LOG = LoggerFactory.getLogger(AnalyticsController.class);
    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private final AnalyticsService analytics;

    @Autowired
    private LeaveWorkAnalytics leaveWorkAnalytics;
    private final ActivityAnalyticsService activity;
    private final TaskSpreadsheetPort spreadsheets;
    private final ExportArchivePort exportArchive;
    private static final String LEAVE_AND_WORK = "Leave and Work";
    private static final List<String> VIEWS = List.of("Overview", "Tasks", "Time", "Work sessions", "Categories", LEAVE_AND_WORK);

    public AnalyticsController(AnalyticsService analytics, ActivityAnalyticsService activity) {
        this(analytics, activity, null, null);
    }

    @Autowired
    public AnalyticsController(
            AnalyticsService analytics,
            ActivityAnalyticsService activity,
            @Autowired(required = false) TaskSpreadsheetPort spreadsheets,
            @Autowired(required = false) ExportArchivePort exportArchive) {
        this.analytics = analytics;
        this.activity = activity;
        this.spreadsheets = spreadsheets;
        this.exportArchive = exportArchive;
    }

    @GetMapping(value = "/analytics/export", produces = "text/csv")
    public ResponseEntity<byte[]> report(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Long category,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return download("productivity-report.csv", spreadsheets.completedCsv(query, category, from, to), CSV);
    }

    @GetMapping(value = "/analytics/export.xlsx", produces = XLSX)
    public ResponseEntity<byte[]> reportExcel(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Long category,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) throws IOException {
        return download("productivity-report.xlsx", spreadsheets.completedXlsx(query, category, from, to),
                MediaType.parseMediaType(XLSX));
    }

    private ResponseEntity<byte[]> download(String filename, byte[] content, MediaType type) {
        if (exportArchive != null) {
            try {
                exportArchive.saveExport(filename, content);
            } catch (IOException ex) {
                LOG.warn("Could not save local export {}", filename, ex);
            }
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(content);
    }

    @GetMapping("/analytics")
    public String analytics(Model model, @RequestParam(defaultValue = "last30") String period,
            @RequestParam(defaultValue = "Overview") String view,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate today = LocalDate.now();
        LocalDate start;
        LocalDate end;
        LocalDate previousStart;
        String rangeError = "";
        if ("custom".equals(period) && (from == null || to == null || to.isBefore(from)
                || ChronoUnit.DAYS.between(from, to) > 365)) {
            rangeError = "Choose a start and end date in order, spanning at most 366 days.";
            period = "week";
        }
        switch (period) {
            case "month" -> {
                start = today.withDayOfMonth(1);
                end = start.plusMonths(1).minusDays(1);
                previousStart = start.minusMonths(1);
            }
            case "quarter" -> {
                int firstMonth = ((today.getMonthValue() - 1) / 3) * 3 + 1;
                start = LocalDate.of(today.getYear(), firstMonth, 1);
                end = start.plusMonths(3).minusDays(1);
                previousStart = start.minusMonths(3);
            }
            case "year" -> {
                start = today.withDayOfYear(1);
                end = start.plusYears(1).minusDays(1);
                previousStart = start.minusYears(1);
            }
            case "custom" -> {
                start = from;
                end = to;
                previousStart = start.minusDays(ChronoUnit.DAYS.between(start, end) + 1);
            }
            case "week" -> {
                start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                end = start.plusDays(6);
                previousStart = start.minusWeeks(1);
            }
            default -> {
                period = "last30";
                start = today.minusDays(29);
                end = today;
                previousStart = start.minusDays(30);
            }
        }
        model.addAttribute("pageTitle", "Analytics");
        String selectedView = VIEWS.contains(view) ? view : "Overview";
        model.addAttribute("period", period);
        model.addAttribute("periodLabel", switch (period) {
            case "week" -> "This week";
            case "month" -> "This month";
            case "quarter" -> "This quarter";
            case "year" -> "This year";
            case "custom" -> "Custom dates";
            default -> "Last 30 days";
        });
        model.addAttribute("view", selectedView);
        model.addAttribute("views", VIEWS);
        model.addAttribute("from", start);
        model.addAttribute("to", end);
        model.addAttribute("rangeError", rangeError);
        if (LEAVE_AND_WORK.equals(selectedView)) {
            model.addAttribute("leaveWorkView", LeaveWorkView.compare(leaveWorkAnalytics.report(start, end),
                    leaveWorkAnalytics.report(previousStart, start.minusDays(1))));
            return "analytics";
        }
        model.addAttribute("activity", activity.report(start, end, previousStart));
        if ("Tasks".equals(selectedView)) {
            model.addAttribute("report", analytics.report(start, end, previousStart, start.minusDays(1), today));
        }
        return "analytics";
    }
}
