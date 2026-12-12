package com.productivity.leavework;

import com.productivity.leavework.LeaveWorkService.Classification;
import com.productivity.leavework.LeaveWorkService.Day;
import com.productivity.leavework.LeaveWorkService.Request;
import com.productivity.leavework.LeaveWorkService.Status;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class LeaveWorkAnalytics {
    private final LeaveWorkService leave;

    LeaveWorkAnalytics(LeaveWorkService leave) {
        this.leave = leave;
    }

    public record LocationTotal(Classification classification, double days) {}
    public record MonthTotal(YearMonth month, List<LocationTotal> locations, double unclassified, long seconds) {}
    public record Report(LocalDate start, LocalDate end, List<LocationTotal> locations, double unclassified, double leaveDays, long seconds, long activity,
                         Map<String, Long> requestCounts, List<MonthTotal> months) {
        public long calendarDays() {
            return ChronoUnit.DAYS.between(start, end) + 1;
        }
    }

    public Report report(LocalDate start, LocalDate end) {
        List<Day> days = leave.days(start, end);
        List<Request> requests = leave.requests(start, end);
        var total = new Totals();
        var months = new LinkedHashMap<YearMonth, Totals>();
        for (Day day : days) {
            total.add(day);
            months.computeIfAbsent(YearMonth.from(day.date()), month -> new Totals()).add(day);
        }
        var requestCounts = new LinkedHashMap<String, Long>();
        for (Status status : Status.values()) {
            requestCounts.put(status.name(), requests.stream().filter(request -> request.status() == status).count());
        }
        return new Report(start, end, total.locations(), total.unclassified, total.days.getOrDefault(Classification.LEAVE, 0d),
                total.seconds, total.activity, requestCounts,
                months.entrySet().stream().map(entry -> {
                    var values = entry.getValue();
                    return new MonthTotal(entry.getKey(), values.locations(), values.unclassified, values.seconds);
                }).toList());
    }

    private static final class Totals {
        private final Map<Classification, Double> days = new EnumMap<>(Classification.class);
        private double unclassified;
        private long seconds;
        private long activity;

        void add(Day day) {
            if (day.classification() == null) {
                unclassified++;
            } else {
                days.merge(day.classification(), day.halfDay() ? 0.5 : 1, Double::sum);
            }
            seconds += day.seconds();
            activity += day.activity();
        }

        List<LocationTotal> locations() {
            var locations = new ArrayList<LocationTotal>();
            for (Classification classification : Classification.values()) {
                locations.add(new LocationTotal(classification, days.getOrDefault(classification, 0d)));
            }
            return locations;
        }
    }
}
