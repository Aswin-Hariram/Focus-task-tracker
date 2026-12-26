package com.productivity.leavework;

import com.productivity.core.common.BuiltInHolidays;
import com.productivity.leavework.LeaveWorkService.Category;
import com.productivity.leavework.LeaveWorkService.Classification;
import com.productivity.leavework.LeaveWorkService.Decision;
import com.productivity.leavework.LeaveWorkService.Draft;
import com.productivity.leavework.LeaveWorkService.Kind;
import com.productivity.leavework.LeaveWorkService.Settings;
import com.productivity.leavework.LeaveWorkService.Status;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.WorkCalendar;
import com.productivity.task.service.WorkCalendar.Reason;
import com.productivity.task.service.WorkCalendar.Location;
import jakarta.servlet.http.HttpServletRequest;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/leave-work-management")
class LeaveWorkController {
    private static final Set<String> TABS = Set.of("overview", "requests", "settings");

    private final LeaveWorkService leave;
    private final WorkCalendar calendar;
    private final TaskService tasks;

    LeaveWorkController(LeaveWorkService leave, WorkCalendar calendar, TaskService tasks) {
        this.leave = leave;
        this.calendar = calendar;
        this.tasks = tasks;
    }

    @GetMapping
    String page(Model model, @RequestParam(defaultValue = "overview") String tab,
                @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                @RequestParam(required = false) Status status,
                @RequestParam(required = false) Category category,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate today = LocalDate.now();
        String view = tab(tab);
        boolean customRange = !view.equals("settings") && validRange(from, to);
        LocalDate workLogDate = date == null ? today : date;
        YearMonth selected = month == null ? YearMonth.from(customRange ? from : workLogDate) : month;
        LocalDate rangeStart = customRange ? from : selected.atDay(1);
        LocalDate rangeEnd = customRange ? to : selected.atEndOfMonth();
        model.addAttribute("rangeFrom", customRange ? from : null);
        model.addAttribute("rangeTo", customRange ? to : null);
        if (!customRange && !view.equals("settings") && (from != null || to != null)) {
            model.addAttribute("rangeError", "Choose a From and To date in order, up to 3,660 days apart.");
        }
        var preferences = calendar.preferences();
        var settings = leave.settings();
        model.addAttribute("pageTitle", "Leave and Work Management");
        model.addAttribute("tab", view);
        model.addAttribute("month", selected);
        model.addAttribute("workToday", today);
        model.addAttribute("balances", leave.balances(selected.getYear()));
        model.addAttribute("categories", Category.values());
        model.addAttribute("preferences", preferences);
        model.addAttribute("workSettings", settings);
        model.addAttribute("weekdays", DayOfWeek.values());
        model.addAttribute("pendingReminder", settings.pendingReminder() && !view.equals("requests") && leave.hasPendingRequests());
        model.addAttribute("inactiveReminder", settings.inactiveReminder() && !calendar.pending(today).isEmpty());

        if (view.equals("settings")) {
            model.addAttribute("holidays", calendar.holidayDetails().stream()
                    .map(WorkCalendar.Holiday::entry).collect(Collectors.joining("\n")));
            model.addAttribute("availableLocations", Location.values());
            model.addAttribute("availableReasons", java.util.Arrays.stream(Reason.values())
                    .filter(reason -> reason != Reason.WORK && reason != Reason.OFFICE).toList());
            model.addAttribute("enabledLocations", calendar.locationChoices());
            model.addAttribute("enabledReasons", calendar.inactivityChoices());
        }
        if (view.equals("overview")) {
            var days = leave.days(selected.atDay(1), selected.atEndOfMonth());
            var filteredDays = !customRange || (rangeStart.equals(selected.atDay(1)) && rangeEnd.equals(selected.atEndOfMonth()))
                    ? days : leave.days(rangeStart, rangeEnd);
            var workLog = leave.days(workLogDate, workLogDate).get(0);
            var totals = Arrays.stream(Classification.values()).collect(Collectors.toMap(value -> value, value ->
                    filteredDays.stream().filter(day -> day.classification() == value ||
                                    (value == Classification.NON_WORKING && day.classification() == Classification.HOLIDAY))
                            .mapToDouble(day -> day.halfDay() ? 0.5 : 1).sum()));
            populateWorkLog(model, workLog);
            model.addAttribute("checkInReminder", !settings.reminderTime().isEmpty() &&
                    !LocalTime.now().isBefore(LocalTime.parse(settings.reminderTime())) &&
                    (workLogDate.equals(today) ? workLog : leave.days(today, today).get(0)).classification() == null);
            model.addAttribute("days", days);
            model.addAttribute("attendance", calendar.attendance(selected.atDay(1), selected.atEndOfMonth()));
            model.addAttribute("publicHolidayNames", BuiltInHolidays.NAMES);
            model.addAttribute("holidayDetails", calendar.holidayDetails().stream()
                    .collect(Collectors.toMap(WorkCalendar.Holiday::date, holiday -> holiday)));
            model.addAttribute("logs", filteredDays.stream().filter(day -> day.logged() || day.activity() > 0 || day.seconds() > 0)
                    .sorted(Comparator.comparing(LeaveWorkService.Day::date).reversed()).toList());
            model.addAttribute("totals", totals);
            model.addAttribute("summaryTypes", List.of(Classification.OFFICE, Classification.WFH_OFFERED,
                    Classification.WFH_TAKEN, Classification.LEAVE, Classification.NON_WORKING));
            model.addAttribute("leading", selected.atDay(1).getDayOfWeek().getValue() - 1);
        }
        if (view.equals("requests")) {
            model.addAttribute("holidayDates", leave.holidayDates());
            var requests = leave.requests(rangeStart, rangeEnd);
            model.addAttribute("pending", requests.stream()
                    .filter(request -> request.status() == Status.PENDING).toList());
            model.addAttribute("history", requests.stream()
                    .filter(request -> request.status() != Status.PENDING)
                    .filter(request -> status == null ? request.status() != Status.REJECTED : request.status() == status)
                    .filter(request -> category == null || request.draft().category() == category)
                    .sorted(Comparator.comparing((LeaveWorkService.Request request) -> request.draft().start())
                            .reversed().thenComparing(Comparator.comparingLong(LeaveWorkService.Request::id).reversed()))
                    .toList());
            model.addAttribute("historyStatus", status);
            model.addAttribute("historyCategory", category);
            model.addAttribute("requestCounts", Arrays.stream(Status.values()).collect(Collectors.toMap(Status::name,
                    value -> requests.stream().filter(request -> request.status() == value).count())));
            var approvedDays = leave.approvedDaysByStatus(rangeStart, rangeEnd);
            model.addAttribute("approvedDaysByStatus", approvedDays);
            model.addAttribute("approvedDays", approvedDays.values().stream().mapToDouble(Double::doubleValue).sum());
            model.addAttribute("kinds", Kind.values());
        }
        model.addAttribute("dayOptions", Classification.values());
        model.addAttribute("nonWorkingReasons", List.of(Reason.WEEKEND, Reason.BREAK));
        return "leave-work";
    }

    @GetMapping("/work-log-panel")
    String workLogPanel(Model model,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        model.addAttribute("workToday", LocalDate.now());
        populateWorkLog(model, leave.days(date, date).get(0));
        return "leave-work :: workLogPanel";
    }

    @GetMapping("/day-updates")
    String dayUpdates(Model model,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        model.addAttribute("dayUpdates", leave.dayUpdates(date));
        return "leave-work :: dayUpdates";
    }

    private void populateWorkLog(Model model, LeaveWorkService.Day workLog) {
        LocalDate workLogDate = workLog.date();
        model.addAttribute("workLog", workLog);
        model.addAttribute("workLogDate", workLogDate);
        String dayType = "Working day";
        if (workLog.classification() == Classification.HOLIDAY || workLog.reason() == Reason.PUBLIC_HOLIDAY) {
            dayType = "Holiday";
        } else if (workLog.classification() == Classification.LEAVE) {
            dayType = "Leave";
        } else if (workLog.classification() == Classification.NON_WORKING) {
            dayType = workLog.reason() == null ? "Weekend" : workLog.reason().getLabel();
        }
        model.addAttribute("workLogDayType", dayType);
        model.addAttribute("workLogPendingTasks", tasks.forBoard(workLogDate).stream()
                .filter(task -> task.getStatus() == TaskStatus.YET_TO_START || task.getStatus() == TaskStatus.IN_PROGRESS)
                .count());
    }

    @GetMapping("/export")
    String export(Model model,
                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (!validRange(from, to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid export date range.");
        }
        var daysByMonth = leave.days(from, to).stream()
                .collect(Collectors.groupingBy(day -> YearMonth.from(day.date())));
        var months = daysByMonth.keySet().stream().sorted().map(month -> {
            var days = daysByMonth.get(month);
            var byDay = days.stream().collect(Collectors.toMap(day -> day.date().getDayOfMonth(), day -> day));
            return new ExportMonth(month.atDay(1), month.lengthOfMonth(), byDay,
                    days.stream().filter(day -> day.classification() == Classification.LEAVE).toList(),
                    days.stream().filter(day -> day.classification() == Classification.WFH_TAKEN).toList());
        }).toList();
        model.addAttribute("months", months);
        model.addAttribute("exportFrom", from);
        model.addAttribute("exportTo", to);
        model.addAttribute("generatedAt", LocalDateTime.now());
        return "leave-work-export";
    }

    public record ExportMonth(LocalDate firstDay, int length, Map<Integer, LeaveWorkService.Day> days,
                              List<LeaveWorkService.Day> leaves, List<LeaveWorkService.Day> wfhTaken) {}

    record SearchResult(String name, String detail, String url) {}
    record SearchPreview(List<SearchResult> matches, long count, boolean hasMore) {}

    @GetMapping("/search-preview")
    @ResponseBody
    SearchPreview searchPreview(@RequestParam(defaultValue = "") String query,
                                @RequestParam(defaultValue = "0") int page, HttpServletRequest request) {
        if (page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid search page");
        }
        var matches = leave.search(query, page);
        var results = matches.stream().map(match -> {
            String range = "from=" + match.date() + "&to=" + match.date();
            String path = request.getContextPath() + "/leave-work-management?";
            String description = match.type() + " · " + match.date();
            if (match.requestId() == null) {
                return new SearchResult(match.note().isBlank() ? "Daily work log" : match.note(),
                        "Daily work log · " + description, path + range + "#daily-work-log");
            }
            String status = "REJECTED".equals(match.status()) ? "&status=REJECTED" : "";
            return new SearchResult(match.note().isBlank() ? "Leave request" : match.note(),
                    "Leave request · " + description, path + "tab=requests&" + range + status +
                    "#request-" + match.requestId());
        }).toList();
        long count = matches.isEmpty() ? 0 : matches.get(0).total();
        return new SearchPreview(results, count, ((long) page + 1) * LeaveWorkService.SEARCH_PAGE_SIZE < count);
    }

    @PostMapping("/day")
    String day(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
               @RequestParam(required = false) Classification classification, @RequestParam(required = false) Reason reason,
               @RequestParam(required = false) Category category, @RequestParam(defaultValue = "false") boolean halfDay,
               @RequestParam(defaultValue = "") String note, @RequestParam(defaultValue = "false") boolean clear,
               @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
               RedirectAttributes redirect) {
        retainRange(redirect, from, to);
        redirect.addAttribute("date", day.toString());
        return change("overview", month, redirect, "Work log updated.",
                () -> {
                    if (!clear && classification == null) {
                        throw new IllegalArgumentException("Choose a classification.");
                    }
                    leave.saveDay(day, clear ? null : classification, reason, category, halfDay, note);
                });
    }

    @PostMapping("/request")
    String request(@RequestParam(required = false) Long id, @RequestParam Kind kind,
                   @RequestParam(required = false) Category category,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                   @RequestParam(defaultValue = "false") boolean halfDay, @RequestParam String note,
                   @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                   RedirectAttributes redirect) {
        retainRange(redirect, from, to);
        return change("requests", month, redirect, "Request saved.",
                () -> leave.saveRequest(id, new Draft(kind, category, start, end, halfDay, note), LocalDate.now()));
    }

    @PostMapping("/decision")
    String decision(@RequestParam(required = false) Long id, @RequestParam Decision decision,
                    @RequestParam(required = false) List<Long> selected,
                    @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                    RedirectAttributes redirect) {
        retainRange(redirect, from, to);
        return change("requests", month, redirect, "Request updated.", () -> {
            if (id != null) {
                leave.decide(id, decision);
            } else if (decision == Decision.REJECTED) {
                leave.rejectPending(selected);
            } else {
                throw new IllegalArgumentException("Choose a request.");
            }
        });
    }

    @PostMapping("/settings")
    String configure(@RequestParam(defaultValue = "false") boolean checkIn,
                     @RequestParam(defaultValue = "false") boolean inactivity, @RequestParam int minimumDays,
                     @RequestParam(required = false) Set<DayOfWeek> weekdays,
                     @RequestParam(required = false) Set<Location> locations, @RequestParam(required = false) Set<Reason> reasons,
                     @RequestParam(defaultValue = "") String holidays, @RequestParam int annual, @RequestParam int sick,
                     @RequestParam int casual, @RequestParam(defaultValue = "false") boolean alternative,
                     @RequestParam(defaultValue = "") String reminderTime,
                     @RequestParam(defaultValue = "false") boolean pendingReminder,
                     @RequestParam(defaultValue = "false") boolean inactiveReminder,
                     @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month, RedirectAttributes redirect) {
        return change("settings", month, redirect, "Settings saved.", () -> {
            var dates = new java.util.LinkedHashMap<LocalDate, WorkCalendar.Holiday>();
            for (String line : holidays.lines().map(String::strip).filter(line -> !line.isEmpty()).toList()) {
                String[] fields = line.split("\\|", 3);
                LocalDate date;
                try {
                    date = LocalDate.parse(fields[0].strip());
                } catch (DateTimeParseException ex) {
                    throw new IllegalArgumentException("Enter each holiday date in YYYY-MM-DD format.");
                }
                String type = fields.length > 1 ? fields[1].strip() : "Company";
                String reason = fields.length > 2 ? fields[2].strip() : "";
                if (!type.equalsIgnoreCase("Company") && !type.equalsIgnoreCase("Optional")) {
                    throw new IllegalArgumentException("Use Company or Optional as the holiday type for " + date + ".");
                }
                if (reason.length() > 200) {
                    throw new IllegalArgumentException("Keep the holiday reason for " + date + " within 200 characters.");
                }
                if (dates.putIfAbsent(date, new WorkCalendar.Holiday(date, type.equalsIgnoreCase("Optional"), reason)) != null) {
                    throw new IllegalArgumentException("Enter only one holiday for " + date + ".");
                }
            }
            leave.configure(new Settings(checkIn, minimumDays, annual, sick, casual, alternative,
                    reminderTime, pendingReminder, inactiveReminder), inactivity, weekdays == null ? Set.of() : weekdays, List.copyOf(dates.values()), locations, reasons);
        });
    }

    private String change(String tab, YearMonth month, RedirectAttributes redirect, String message, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("success", message);
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        redirect.addAllAttributes(Map.of("tab", tab, "month", month.toString()));
        return "redirect:/leave-work-management";
    }

    private static void retainRange(RedirectAttributes redirect, LocalDate from, LocalDate to) {
        if (validRange(from, to)) {
            redirect.addAttribute("from", from.toString());
            redirect.addAttribute("to", to.toString());
        }
    }

    private static boolean validRange(LocalDate from, LocalDate to) {
        return from != null && to != null && from.getYear() >= 1 && to.getYear() <= 9999
                && !to.isBefore(from) && ChronoUnit.DAYS.between(from, to) <= 3660;
    }

    private String tab(String value) {
        return TABS.contains(value) ? value : "overview";
    }
}
