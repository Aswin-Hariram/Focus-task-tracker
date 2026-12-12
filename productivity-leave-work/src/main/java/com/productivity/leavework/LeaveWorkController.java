package com.productivity.leavework;

import com.productivity.leavework.LeaveWorkService.Category;
import com.productivity.leavework.LeaveWorkService.Classification;
import com.productivity.leavework.LeaveWorkService.Decision;
import com.productivity.leavework.LeaveWorkService.Draft;
import com.productivity.leavework.LeaveWorkService.Kind;
import com.productivity.leavework.LeaveWorkService.Settings;
import com.productivity.leavework.LeaveWorkService.Status;
import com.productivity.task.service.WorkCalendar;
import com.productivity.task.service.WorkCalendar.Reason;
import com.productivity.task.service.WorkCalendar.Location;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/leave-work-management")
class LeaveWorkController {
    private static final Set<String> TABS = Set.of("overview", "requests", "settings");

    private final LeaveWorkService leave;
    private final WorkCalendar calendar;

    LeaveWorkController(LeaveWorkService leave, WorkCalendar calendar) {
        this.leave = leave;
        this.calendar = calendar;
    }

    @GetMapping
    String page(Model model, @RequestParam(defaultValue = "overview") String tab,
                @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                @RequestParam(required = false) Status status,
                @RequestParam(required = false) Category category,
                @RequestParam(required = false) Integer year) {
        LocalDate today = LocalDate.now();
        YearMonth selected = month == null ? YearMonth.from(today) : month;
        String view = tab(tab);
        var preferences = calendar.preferences();
        var settings = leave.settings();
        var requests = leave.requests(selected);
        var pending = requests.stream().filter(request -> request.status() == Status.PENDING).toList();
        var holidays = calendar.holidays();
        model.addAttribute("pageTitle", "Leave and Work Management");
        model.addAttribute("tab", view);
        model.addAttribute("month", selected);
        model.addAttribute("workToday", today);
        model.addAttribute("balances", leave.balances(selected.getYear()));
        model.addAttribute("categories", Category.values());
        model.addAttribute("preferences", preferences);
        model.addAttribute("workSettings", settings);
        model.addAttribute("weekdays", DayOfWeek.values());
        model.addAttribute("holidayDates", holidays);
        model.addAttribute("holidays", holidays.stream().map(LocalDate::toString).collect(Collectors.joining("\n")));
        model.addAttribute("pendingReminder", settings.pendingReminder() && !pending.isEmpty());
        model.addAttribute("inactiveReminder", settings.inactiveReminder() && !calendar.pending(today).isEmpty());

        if (view.equals("settings")) {
            model.addAttribute("availableLocations", Location.values());
            model.addAttribute("availableReasons", Reason.values());
            model.addAttribute("enabledLocations", calendar.locationChoices());
            model.addAttribute("enabledReasons", calendar.inactivityChoices());
        }
        if (view.equals("overview")) {
            var days = leave.days(selected.atDay(1), selected.atEndOfMonth());
            var todayLog = leave.days(today, today).get(0);
            var totals = Arrays.stream(Classification.values()).collect(Collectors.toMap(value -> value, value ->
                    days.stream().filter(day -> day.classification() == value ||
                                    (value == Classification.NON_WORKING && day.classification() == Classification.HOLIDAY))
                            .mapToDouble(day -> day.halfDay() ? 0.5 : 1).sum()));
            model.addAttribute("todayLog", todayLog);
            model.addAttribute("checkInReminder", settings.checkIn() && !settings.reminderTime().isEmpty() &&
                    !LocalTime.now().isBefore(LocalTime.parse(settings.reminderTime())) &&
                    todayLog.classification() == null);
            model.addAttribute("days", days);
            model.addAttribute("logs", days.stream().filter(day -> day.logged() || day.activity() > 0 || day.seconds() > 0)
                    .sorted(Comparator.comparing(LeaveWorkService.Day::date).reversed()).toList());
            model.addAttribute("totals", totals);
            model.addAttribute("summaryTypes", List.of(Classification.OFFICE, Classification.WFH_OFFERED,
                    Classification.WFH_TAKEN, Classification.LEAVE, Classification.NON_WORKING));
            model.addAttribute("leading", selected.atDay(1).getDayOfWeek().getValue() - 1);
        }
        if (view.equals("requests")) {
            int historyYear = year != null && year >= 1 && year <= 9999 ? year : selected.getYear();
            var history = leave.history(historyYear);
            model.addAttribute("pending", pending);
            model.addAttribute("history", history.stream()
                    .filter(request -> status == null ? request.status() != Status.REJECTED : request.status() == status)
                    .filter(request -> category == null || request.draft().category() == category).toList());
            model.addAttribute("historyStatus", status);
            model.addAttribute("historyCategory", category);
            model.addAttribute("historyYear", historyYear);
            model.addAttribute("historyYears", leave.historyYears(today.getYear(), historyYear));
            model.addAttribute("requestCounts", Arrays.stream(Status.values()).collect(Collectors.toMap(Status::name,
                    value -> requests.stream().filter(request -> request.status() == value).count())));
            model.addAttribute("approvedDays", leave.days(selected.atDay(1), selected.atEndOfMonth()).stream()
                    .filter(day -> day.requestId() != null).mapToDouble(day -> day.halfDay() ? 0.5 : 1).sum());
            model.addAttribute("kinds", Kind.values());
        }
        model.addAttribute("dayOptions", Arrays.stream(Classification.values())
                .filter(value -> value != Classification.HOLIDAY).toList());
        model.addAttribute("nonWorkingReasons", List.of(Reason.WEEKEND, Reason.PUBLIC_HOLIDAY, Reason.BREAK));
        return "leave-work";
    }

    @PostMapping("/day")
    String day(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
               @RequestParam(required = false) Classification classification, @RequestParam(required = false) Reason reason,
               @RequestParam(required = false) Category category, @RequestParam(defaultValue = "false") boolean halfDay,
               @RequestParam(defaultValue = "") String note, @RequestParam(defaultValue = "false") boolean clear,
               @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
               RedirectAttributes redirect) {
        return change("overview", month, redirect, "Work log updated.",
                () -> leave.saveDay(day, clear ? null : classification, reason, category, halfDay, note));
    }

    @PostMapping("/request")
    String request(@RequestParam(required = false) Long id, @RequestParam Kind kind,
                   @RequestParam(required = false) Category category,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                   @RequestParam(defaultValue = "false") boolean halfDay, @RequestParam String note,
                   @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                   @RequestParam(required = false) Integer year, RedirectAttributes redirect) {
        if (year != null) redirect.addAttribute("year", year);
        return change("requests", month, redirect, "Request saved.",
                () -> leave.saveRequest(id, new Draft(kind, category, start, end, halfDay, note), LocalDate.now()));
    }

    @PostMapping("/decision")
    String decision(@RequestParam(required = false) Long id, @RequestParam Decision decision,
                    @RequestParam(required = false) List<Long> selected, @RequestParam(required = false) Integer year,
                    @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month, RedirectAttributes redirect) {
        if (year != null) redirect.addAttribute("year", year);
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
            Set<LocalDate> dates;
            try {
                dates = holidays.lines().map(String::strip).filter(line -> !line.isEmpty())
                        .map(LocalDate::parse).collect(Collectors.toSet());
            } catch (DateTimeParseException ex) {
                throw new IllegalArgumentException("Enter one holiday per line in YYYY-MM-DD format.");
            }
            leave.configure(new Settings(checkIn, minimumDays, annual, sick, casual, alternative,
                    reminderTime, pendingReminder, inactiveReminder), inactivity, weekdays == null ? Set.of() : weekdays, dates, locations, reasons);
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

    private String tab(String value) {
        return TABS.contains(value) ? value : "overview";
    }
}
