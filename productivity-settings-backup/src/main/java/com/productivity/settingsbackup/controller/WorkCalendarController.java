package com.productivity.settingsbackup.controller;

import com.productivity.task.service.WorkCalendar;
import com.productivity.task.service.WorkCalendar.Day;
import com.productivity.task.service.WorkCalendar.Reason;
import com.productivity.task.service.WorkCalendar.Location;
import java.time.YearMonth;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ResponseBody;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class WorkCalendarController {
    private final WorkCalendar calendar;

    public WorkCalendarController(WorkCalendar calendar) {
        this.calendar = calendar;
    }

    @GetMapping("/settings/work-calendar")
    public String settings(Model model,
                           @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        YearMonth selectedMonth = month == null ? YearMonth.now() : month;
        model.addAttribute("workLogMonth", selectedMonth);
        model.addAttribute("locationCounts", calendar.monthlyCounts(selectedMonth.atDay(1)));
        model.addAttribute("locationHistory", calendar.locations(LocalDate.of(1, 1, 1), LocalDate.now()).values());
        model.addAttribute("workLocations", Location.values());
        model.addAttribute("pageTitle", "Daily Work Log");
        model.addAttribute("preferences", calendar.preferences());
        model.addAttribute("weekdays", DayOfWeek.values());
        model.addAttribute("holidays", calendar.holidays().stream().map(LocalDate::toString)
                .collect(Collectors.joining("\n")));
        model.addAttribute("history", calendar.history());
        model.addAttribute("workReasons", Reason.values());
        return "work-calendar-settings";
    }

    @PostMapping("/settings/work-calendar")
    public String configure(@RequestParam(defaultValue = "false") boolean enabled,
                            @RequestParam(required = false) Set<DayOfWeek> weekdays,
                            @RequestParam(defaultValue = "") String holidays,
                            RedirectAttributes redirect) {
        try {
            var dates = holidays.lines().map(String::strip).filter(line -> !line.isEmpty())
                    .map(LocalDate::parse).collect(Collectors.toSet());
            calendar.configure(enabled, weekdays == null ? Set.of() : weekdays, dates);
            redirect.addFlashAttribute("success", "Work calendar settings saved.");
        } catch (DateTimeParseException ex) {
            redirect.addFlashAttribute("error", "Enter holidays as YYYY-MM-DD, one date per line.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/settings/work-calendar";
    }

    @PostMapping("/settings/work-calendar/reason")
    public String reason(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                         @RequestParam Reason reason, RedirectAttributes redirect) {
        try {
            calendar.saveReason(day, reason, LocalDate.now());
            redirect.addFlashAttribute("success", "Reason saved.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/settings/work-calendar#work-calendar-history";
    }

    @PostMapping("/dashboard/work-calendar")
    public String save(@RequestParam List<String> day, @RequestParam List<Reason> reason,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dashboardDate) {
        if (day.size() != reason.size() || reason.contains(null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a reason for every day.");
        }
        var selections = new LinkedHashMap<LocalDate, Reason>();
        try {
            for (int index = 0; index < day.size(); index++) {
                selections.put(LocalDate.parse(day.get(index)), reason.get(index));
            }
        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid calendar date.", ex);
        }
        try {
            calendar.savePending(selections, LocalDate.now());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
        return dashboardRedirect(dashboardDate);
    }

    @PostMapping("/dashboard/work-calendar/snooze")
    public String snooze(@RequestParam(required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dashboardDate) {
        calendar.snooze(LocalDate.now());
        return dashboardRedirect(dashboardDate);
    }

    private String dashboardRedirect(LocalDate date) {
        return date == null ? "redirect:/dashboard" : "redirect:/dashboard?date=" + date;
    }

    @PostMapping("/work-log/check-in/claim")
    @ResponseBody
    public ResponseEntity<Map<String, LocalDate>> claim(@RequestParam(defaultValue = "false") boolean afterTaskUpdate) {
        LocalDate today = LocalDate.now();
        return calendar.claimCheckIn(today, afterTaskUpdate) ? ResponseEntity.ok(Map.of("date", today))
                : ResponseEntity.noContent().build();
    }

    @PostMapping("/work-log/check-in/defer")
    @ResponseBody
    public ResponseEntity<Void> deferCheckIn() {
        calendar.deferLocationCheckIn(LocalDate.now());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/work-log/check-in/disable")
    @ResponseBody
    public ResponseEntity<Void> skipCheckInPrompts() {
        calendar.skipLocationCheckInPrompts(LocalDate.now());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/work-log/check-in")
    @ResponseBody
    public CurrentCheckIn currentCheckIn() {
        var now = java.time.ZonedDateTime.now();
        LocalDate today = now.toLocalDate();
        calendar.autoCheckOutOverdue(today, now.toLocalTime(), now.getZone());
        var saved = calendar.locations(today, today).getOrDefault(today, new WorkCalendar.CheckIn(today, null, ""));
        var coStatus = calendar.checkOutStatus(today, now.toLocalTime(), now.getZone());
        var reminder = calendar.checkInReminder(today, now.toLocalTime());
        return new CurrentCheckIn(today, saved.location(), saved.note(), reminder,
                calendar.checkInRequiresWorkOverride(today),
                today.plusDays(1).atStartOfDay(now.getZone()).toInstant().toEpochMilli(),
                coStatus.canCheckOut(), coStatus.canReCheckIn(), coStatus.reminderDue());
    }

    public record CurrentCheckIn(LocalDate date, Location location, String note,
                                 WorkCalendar.CheckInReminder reminder, boolean workOverrideRequired,
                                 long nextDay, boolean canCheckOut, boolean canReCheckIn,
                                 boolean checkOutReminderDue) {}

    @PostMapping("/work-log/check-in")
    @ResponseBody
    public ResponseEntity<?> checkIn(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                                     @RequestParam(required = false) Location location,
                                     @RequestParam(defaultValue = "") String note,
                                     @RequestParam(defaultValue = "false") boolean workOverride) {
        if (location == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "Choose a work location."));
        }
        try {
            calendar.saveLocation(day, location, note, LocalDate.now(), false, workOverride);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
        }
    }

    @PostMapping("/work-log/check-out")
    public String checkOut(@RequestParam(required = false) String returnTo, RedirectAttributes redirect) {
        if (calendar.checkOut(LocalDate.now())) {
            redirect.addFlashAttribute("success", "Checked out. Your work time was recorded.");
        } else {
            redirect.addFlashAttribute("error", "There is no open check-in for today.");
        }
        return safeReturnRedirect(returnTo);
    }

    @PostMapping("/work-log/check-in/resume")
    public String reCheckIn(@RequestParam(required = false) String returnTo, RedirectAttributes redirect) {
        if (calendar.reCheckIn(LocalDate.now())) {
            redirect.addFlashAttribute("success", "Checked back in. Continuing today’s work log.");
        } else {
            redirect.addFlashAttribute("error", "No completed check-in found to resume for today.");
        }
        return safeReturnRedirect(returnTo);
    }

    @PostMapping("/work-log/check-out/snooze")
    @ResponseBody
    public ResponseEntity<Void> snoozeCheckOut() {
        calendar.snoozeCheckOutReminder(LocalDate.now());
        return ResponseEntity.noContent().build();
    }

    private String safeReturnRedirect(String returnTo) {
        if (returnTo != null && returnTo.startsWith("/") && !returnTo.startsWith("//") && !returnTo.contains("\r") && !returnTo.contains("\n")) {
            return "redirect:" + returnTo;
        }
        return "redirect:/leave-work-management";
    }

    @PostMapping("/settings/work-calendar/location")
    public String editLocation(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                               @RequestParam Location location, @RequestParam(defaultValue = "") String note,
                               RedirectAttributes redirect) {
        saveLocation(day, location, note, true);
        redirect.addFlashAttribute("success", "Work location saved.");
        return "redirect:/settings/work-calendar#location-history";
    }

    private void saveLocation(LocalDate day, Location location, String note, boolean editHistory) {
        try {
            calendar.saveLocation(day, location, note, LocalDate.now(), editHistory, false);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/settings/work-calendar/location-preview")
    public String locationPreview(Model model) {
        model.addAttribute("pageTitle", "Work location check-in preview");
        model.addAttribute("workLocationPreview", true);
        return "work-location-preview";
    }

    @GetMapping("/settings/work-calendar/preview")
    public String preview(Model model) {
        model.addAttribute("pageTitle", "Inactivity reminder preview");
        model.addAttribute("workReminderPreview", true);
        model.addAttribute("workReasons", calendar.reminderChoices());
        model.addAttribute("missedWorkDays", List.of(
                new Day(LocalDate.of(2026, 12, 9), Reason.LEAVE, false),
                new Day(LocalDate.of(2026, 12, 10), Reason.LEAVE, false),
                new Day(LocalDate.of(2026, 12, 11), Reason.OFFLINE, false)));
        return "work-calendar-preview";
    }
}
