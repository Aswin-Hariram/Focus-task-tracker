package com.productivity.analytics.service;

import com.productivity.category.entity.Category;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TimerInterval;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ActivityAnalyticsServiceTest {
    @Test
    void includesEveryWorkedCategoryInTheSameTrend() {
        LocalDate day = LocalDate.of(2026, 11, 27);
        var activity = mock(TaskActivityRepository.class);
        var logs = mock(TaskTimeLogRepository.class);
        List<String> names = List.of("Design", "Engineering", "Operations", "Product");
        var sessions = names.stream().map(name -> {
            var category = new Category();
            category.setName(name);
            var task = new Task();
            task.setName(name);
            task.setCategory(category);
            return new TaskTimeLog(task, day.atTime(9, 0), day.atTime(9, 10), 600, null);
        }).toList();
        when(logs.findOverlapping(day.minusDays(2).atStartOfDay(), day.plusDays(2).atStartOfDay()))
                .thenReturn(sessions);

        var report = new ActivityAnalyticsService(activity, logs)
                .report(day, day.plusDays(1), day.minusDays(2)).categoryAnalytics();

        assertThat(report.trendSeries()).extracting(ActivityAnalyticsService.CategoryFocus::name)
                .containsExactlyElementsOf(names);
        assertThat(report.trend()).hasSize(2);
        assertThat(report.trend().get(0).values()).hasSize(4)
                .allSatisfy(value -> assertThat(value.seconds()).isEqualTo(600));
        assertThat(report.trend().get(1).values()).hasSize(4)
                .allSatisfy(value -> assertThat(value.seconds()).isZero());
    }

    @Test
    void combinesActivityAndClipsLoggedWorkToTheSelectedDays() {
        LocalDate day = LocalDate.of(2026, 11, 27);
        LocalDate previous = day.minusDays(1);
        var activity = mock(TaskActivityRepository.class);
        var logs = mock(TaskTimeLogRepository.class);
        var task = new Task();
        task.setId(1L);
        task.setName("Read");
        var complete = new TaskActivity(1L, "Read", 0L, "Uncategorized", "#62748a",
                Action.COMPLETED, TaskStatus.COMPLETED, TaskStatus.IN_PROGRESS, day.atTime(9, 0), null);
        var earlierStatus = new TaskActivity(1L, "Read", 0L, "Uncategorized", "#62748a",
                Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START, day.atTime(8, 0), null);
        var deleted = new TaskActivity(1L, "Read", 0L, "Uncategorized", "#62748a",
                Action.DELETED, TaskStatus.COMPLETED, null, day.atTime(10, 0), null);
        var log = new TaskTimeLog(task, previous.atTime(23, 50), day.atTime(0, 10), 900, null);
        log.setTimerIntervals(List.of(new TimerInterval(previous.atTime(23, 50), day.atTime(0, 5))));
        when(activity.search("", null, previous.atStartOfDay(), day.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(deleted, complete, earlierStatus));
        when(logs.findOverlapping(previous.atStartOfDay(), day.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(log));

        var report = new ActivityAnalyticsService(activity, logs).report(day, day, previous);

        assertThat(report.activities()).isEqualTo(4);
        assertThat(report.completed()).isEqualTo(1);
        assertThat(report.worked()).isEqualTo("5m");
        assertThat(report.workedChange()).isEqualTo("-50%");
        assertThat(report.activeDays()).isEqualTo(1);
        assertThat(report.points()).containsExactly(new ActivityAnalyticsService.Point("27 Nov", 4, 300));
        assertThat(report.statuses()).extracting(ActivityAnalyticsService.StatusSlice::label)
                .containsExactly("Yet to start", "In progress", "Completed", "Deleted", "Blocked/Closed");
        assertThat(report.statuses()).extracting(ActivityAnalyticsService.StatusSlice::count)
                .containsExactly(0L, 0L, 0L, 1L, 0L);
        assertThat(report.categories()).containsExactly(new ActivityAnalyticsService.CategoryTime("Uncategorized", "5m", 100, "tag"));
        assertThat(report.heatmap().get(4).get(0).label()).isEqualTo("Fri 00:00 · 1 activities");
        assertThat(report.sessions()).hasSize(1);
        var categoryReport = report.categoryAnalytics();
        assertThat(categoryReport.comparisons()).containsExactly(new ActivityAnalyticsService.CategoryComparison(
                "Uncategorized", "#2276f5", "tag", "5m", "10m", "-50%"));
        assertThat(categoryReport.trend()).containsExactly(new ActivityAnalyticsService.CategoryPoint(
                "27 Nov", List.of(new ActivityAnalyticsService.CategoryValue(300, "5m"))));
        assertThat(categoryReport.focus()).extracting(ActivityAnalyticsService.CategoryFocus::percent).containsExactly(100);
        assertThat(report.workSessions().total()).isEqualTo(1);
        assertThat(report.workSessions().average()).isEqualTo("15m");
        assertThat(report.workSessions().averageSeconds()).isEqualTo(900);
        assertThat(report.workSessions().trend()).containsExactly(
                new ActivityAnalyticsService.SessionPoint("27 Nov", 1, 300, "5m"));
        assertThat(report.workSessions().distribution()).extracting(ActivityAnalyticsService.StatusSlice::count)
                .containsExactly(0L, 0L, 1L, 0L, 0L);
        assertThat(report.workSessions().weekdays()).allMatch(weekday -> weekday.count() == 0);
    }
}
