package com.productivity.analytics.service;

import com.productivity.leavework.LeaveWorkAnalytics.Report;
import com.productivity.leavework.LeaveWorkService.Classification;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public record LeaveWorkView(Report report, List<Slice> slices, String stops, double classifiedDays,
                            List<Comparison> comparisons) {
    public record Slice(Classification classification, String color, double days, int percent, double share) {}
    public record Comparison(Classification classification, String color, double current, double previous) {
        public double change() { return current - previous; }
    }

    public static LeaveWorkView compare(Report current, Report previous) {
        double classifiedDays = current.locations().stream().mapToDouble(location -> location.days()).sum();
        var slices = new ArrayList<Slice>();
        var stops = new ArrayList<String>();
        var comparisons = new ArrayList<Comparison>();
        double position = 0;
        for (int index = 0; index < current.locations().size(); index++) {
            var location = current.locations().get(index);
            double days = location.days();
            double before = previous.locations().get(index).days();
            String color = color(location.classification());
            if (days > 0 || before > 0) {
                comparisons.add(new Comparison(location.classification(), color, days, before));
            }
            if (days > 0) {
                double share = 100 * days / classifiedDays;
                slices.add(new Slice(location.classification(), color, days, (int) Math.round(share), share));
                stops.add(String.format(Locale.ROOT, "%s %.4f%% %.4f%%", color, position, position + share));
                position += share;
            }
        }
        return new LeaveWorkView(current, List.copyOf(slices), String.join(", ", stops), classifiedDays,
                List.copyOf(comparisons));
    }

    public static String color(Classification classification) {
        return switch (classification) {
            case OFFICE -> "#3983f8";
            case WFH_OFFERED -> "#21b75c";
            case WFH_TAKEN -> "#a36af3";
            case LEAVE -> "#ee941f";
            case HOLIDAY -> "#ef5779";
            case NON_WORKING -> "#94a3b8";
            case OTHERS -> "#38b6bb";
        };
    }

    public static String days(double days) {
        return String.format(Locale.ROOT, days % 1 == 0 ? "%.0f" : "%.1f", days);
    }
}
