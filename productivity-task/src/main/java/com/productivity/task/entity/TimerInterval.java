package com.productivity.task.entity;

import jakarta.persistence.AttributeConverter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public record TimerInterval(LocalDateTime start, LocalDateTime end) {
    public static void addLegacyIntervals(List<TimerInterval> intervals, Map<LocalDate, Long> daily, LocalDateTime end) {
        daily.forEach((day, seconds) -> {
            if (seconds > 0) {
                LocalDateTime dayEnd = day.plusDays(1).atStartOfDay();
                LocalDateTime intervalEnd = end != null && end.toLocalDate().equals(day) ? end : dayEnd;
                if (intervalEnd.minusSeconds(seconds).toLocalDate().isBefore(day)) intervalEnd = dayEnd;
                intervals.add(new TimerInterval(intervalEnd.minusSeconds(seconds), intervalEnd));
            }
        });
    }

    public static class Converter implements AttributeConverter<List<TimerInterval>, String> {
        @Override
        public String convertToDatabaseColumn(List<TimerInterval> intervals) {
            return intervals == null ? null : intervals.stream()
                    .map(interval -> interval.start + "/" + interval.end)
                    .collect(Collectors.joining(","));
        }

        @Override
        public List<TimerInterval> convertToEntityAttribute(String value) {
            if (value == null) return null;
            if (value.isEmpty()) return new ArrayList<>();
            return Arrays.stream(value.split(",")).map(interval -> {
                String[] times = interval.split("/", 2);
                return new TimerInterval(LocalDateTime.parse(times[0]), LocalDateTime.parse(times[1]));
            }).collect(Collectors.toCollection(ArrayList::new));
        }
    }
}
