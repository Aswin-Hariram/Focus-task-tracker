package com.productivity.history.controller;

import com.productivity.category.service.CategoryService;
import com.productivity.history.service.HistoryService;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.service.TaskService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ui.ConcurrentModel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HistoryControllerTest {
    @Mock private TaskActivityRepository activity;
    @Mock private CategoryService categories;
    @Mock private TaskService tasks;
    @Mock private TaskTimeLogRepository timeLogs;
    @Mock private com.productivity.progress.service.TaskTimelineService taskTimelines;
    private HistoryController controller;

    @BeforeEach
    void setUp() {
        HistoryService historyService = new HistoryService(tasks, null, null, activity, timeLogs);
        controller = new HistoryController(historyService, categories, tasks, taskTimelines);
    }

    @Test
    void filtersFeedByActionAndShowsFullTaskTimeline() {
        LocalDate today = LocalDate.now();
        LocalDate from = today.minusDays(5);
        TaskActivity completed = new TaskActivity(1L, "Plan", 10L, "Work", "#2563EB",
                Action.COMPLETED, TaskStatus.COMPLETED, TaskStatus.IN_PROGRESS, today.atTime(10, 0), null);
        TaskActivity created = new TaskActivity(1L, "Plan", 10L, "Work", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, from.atTime(9, 0), null);
        when(activity.search("plan", 10L, from.atStartOfDay(), today.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(completed, created));
        when(activity.findByTaskIdOrderByOccurredAtDescIdDesc(1L)).thenReturn(List.of(completed, created));

        var model = new ConcurrentModel();
        String view = controller.history(" plan ", 10L, from, today, Action.COMPLETED,
                null, null, "activity", "timeline", "newest", model);

        assertThat(view).isEqualTo("history");
        assertThat(model.getAttribute("total")).isEqualTo(2);
        assertThat(model.getAttribute("selected")).isEqualTo(completed);
        assertThat(model.getAttribute("taskEvents")).isEqualTo(List.of(completed, created));
        assertThat(model.getAttribute("earlierCount")).isEqualTo(0L);
        assertThat(model.getAttribute("timeline")).isEqualTo(true);
    }

    @Test
    void filtersBlockedOrClosedStatusChanges() {
        LocalDate today = LocalDate.now();
        TaskActivity inProgress = new TaskActivity(1L, "Plan", 10L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START, today.atTime(9, 0), null);
        TaskActivity blocked = new TaskActivity(1L, "Plan", 10L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.BLOCKED, TaskStatus.IN_PROGRESS, today.atTime(10, 0), null);
        when(activity.search("", null, today.atStartOfDay(), today.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(blocked, inProgress));

        var model = new ConcurrentModel();
        controller.history(null, null, today, today, Action.STATUS_CHANGED, TaskStatus.BLOCKED,
                null, "activity", "list", "newest", model);

        assertThat(model.getAttribute("groups")).isEqualTo(java.util.Map.of(today, List.of(blocked)));
        assertThat(model.getAttribute("selected")).isEqualTo(blocked);
    }

    @Test
    void sortsActivityDaysAndEventsOldestFirstInBothViews() {
        LocalDate today = LocalDate.now();
        LocalDate earlier = today.minusDays(5);
        TaskActivity oldest = new TaskActivity(1L, "First", 10L, "Work", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, earlier.atTime(9, 0), null);
        TaskActivity morning = new TaskActivity(2L, "Second", 10L, "Work", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, today.atTime(9, 0), null);
        TaskActivity afternoon = new TaskActivity(3L, "Third", 10L, "Work", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, today.atTime(14, 0), null);
        when(activity.search("", null, earlier.atStartOfDay(), today.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(afternoon, morning, oldest));

        for (String view : List.of("list", "timeline")) {
            var model = new ConcurrentModel();
            controller.history(null, null, earlier, today, null, null, null, "activity", view, "oldest", model);

            var groups = (java.util.Map<?, ?>) model.getAttribute("groups");
            assertThat(List.copyOf(groups.keySet())).isEqualTo(List.of(earlier, today));
            assertThat(groups.get(today)).isEqualTo(List.of(morning, afternoon));
            assertThat(model.getAttribute("selected")).isEqualTo(oldest);
        }
    }

    @Test
    void handlesReversedDatesWithoutQueryingActivity() {
        LocalDate today = LocalDate.now();
        var model = new ConcurrentModel();

        assertThat(controller.history(null, null, today, today.minusDays(1), null, null, null,
                "activity", "list", "newest", model)).isEqualTo("history");
        assertThat(model.getAttribute("invalidRange")).isEqualTo(true);
        assertThat(model.getAttribute("error")).isEqualTo("End date cannot be before the start date");
        assertThat(model.getAttribute("total")).isEqualTo(0);
        verifyNoInteractions(activity);
    }

    @Test
    void includesStatusChangesAndWorkSessionsInHistoryAndTaskPanel() {
        LocalDate today = LocalDate.now();
        com.productivity.category.entity.Category cat = new com.productivity.category.entity.Category();
        cat.setName("Work");
        cat.setColor("#2563EB");

        com.productivity.task.entity.Task task = new com.productivity.task.entity.Task();
        task.setId(5L);
        task.setName("Feature Implementation");
        task.setCategory(cat);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.restoreAuditTimestamps(today.minusDays(2).atTime(9, 0), today.minusDays(1).atTime(14, 0));

        com.productivity.task.entity.TaskTimeLog log = new com.productivity.task.entity.TaskTimeLog(
                task,
                today.atTime(10, 0),
                today.atTime(11, 0),
                3600L,
                "Coding sprint"
        );
        log.setId(101L);

        when(timeLogs.findForWorkSummary(any(), any())).thenReturn(List.of(log));
        when(tasks.search(any(), any())).thenReturn(List.of(task));
        when(tasks.findById(5L)).thenReturn(java.util.Optional.of(task));
        when(timeLogs.findByTaskIdOrderByStartedAtDesc(5L)).thenReturn(List.of(log));

        var model = new ConcurrentModel();
        String view = controller.history(null, null, null, null, null, null, null, "activity", "timeline", "newest", model);

        assertThat(view).isEqualTo("history");
        List<?> actionTabs = (List<?>) model.getAttribute("actionTabs");
        assertThat(actionTabs.contains(Action.SESSION)).isTrue();
        assertThat(actionTabs.contains(Action.STATUS_CHANGED)).isTrue();

        @SuppressWarnings("unchecked")
        java.util.Map<LocalDate, List<TaskActivity>> groups = (java.util.Map<LocalDate, List<TaskActivity>>) model.getAttribute("groups");
        assertThat(groups).isNotEmpty();

        List<TaskActivity> allActivities = groups.values().stream().flatMap(List::stream).toList();
        assertThat(allActivities).anyMatch(a -> a.getAction() == Action.SESSION && "Coding sprint".equals(a.getNote()));
        assertThat(allActivities).anyMatch(a -> a.getAction() == Action.STATUS_CHANGED && a.getStatus() == TaskStatus.IN_PROGRESS);

        @SuppressWarnings("unchecked")
        List<TaskActivity> taskEvents = (List<TaskActivity>) model.getAttribute("taskEvents");
        assertThat(taskEvents).anyMatch(e -> e.getAction() == Action.SESSION);
        assertThat(taskEvents).anyMatch(e -> e.getAction() == Action.STATUS_CHANGED);
    }

    @Test
    void deduplicatesSpuriousUpdatedAndDuplicateCreatedOnTaskCreation() {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        TaskActivity updatedSpurious = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.UPDATED, TaskStatus.YET_TO_START, null, now, null);
        updatedSpurious.setId(3L);
        TaskActivity created1 = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, now, null);
        created1.setId(2L);
        TaskActivity created2 = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, now, null);
        created2.setId(1L);

        List<TaskActivity> deduplicated = controller.deduplicateActivities(List.of(updatedSpurious, created1, created2));
        assertThat(deduplicated).hasSize(1);
        assertThat(deduplicated.get(0).getAction()).isEqualTo(Action.CREATED);
        assertThat(deduplicated.get(0).getTaskId()).isEqualTo(10L);
    }

    @Test
    void hidesGenericUpdatesAlongsideStatusChangesAndWorkSessions() {
        var start = java.time.LocalDateTime.of(2026, 12, 14, 9, 0);
        var end = start.plusHours(1);
        TaskActivity started = new TaskActivity(10L, "Task", 1L, "General", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START, start, "Started");
        TaskActivity session = new TaskActivity(10L, "Task", 1L, "General", "#2563EB",
                Action.SESSION, TaskStatus.IN_PROGRESS, null, end, "Session notes");
        session.setSessionStartedAt(start.plusMinutes(5));
        TaskActivity extraAtStart = new TaskActivity(10L, "Task", 1L, "General", "#2563EB",
                Action.UPDATED, TaskStatus.IN_PROGRESS, null, start.plusSeconds(1), null);
        TaskActivity extraAtEnd = new TaskActivity(10L, "Task", 1L, "General", "#2563EB",
                Action.UPDATED, TaskStatus.IN_PROGRESS, null, end, null);
        TaskActivity otherTaskUpdate = new TaskActivity(11L, "Other task", 1L, "General", "#2563EB",
                Action.UPDATED, TaskStatus.IN_PROGRESS, null, end, null);

        assertThat(controller.deduplicateActivities(List.of(extraAtEnd, session, otherTaskUpdate, extraAtStart, started)))
                .containsExactly(session, otherTaskUpdate, started);
    }

    @Test
    void preservesLegitimateUpdateLater() {
        java.time.LocalDateTime createdTime = java.time.LocalDateTime.now().minusHours(2);
        java.time.LocalDateTime updatedTime = java.time.LocalDateTime.now();
        TaskActivity created = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, createdTime, null);
        created.setId(1L);
        TaskActivity updated = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.UPDATED, TaskStatus.YET_TO_START, null, updatedTime, null);
        updated.setId(2L);

        List<TaskActivity> deduplicated = controller.deduplicateActivities(List.of(updated, created));
        assertThat(deduplicated).hasSize(2);
    }

    @Test
    void groupsConsecutiveSessionsForSameTaskInTimeline() {
        java.time.LocalDateTime today1200 = java.time.LocalDate.now().atTime(12, 0);
        java.time.LocalDateTime today1230 = java.time.LocalDate.now().atTime(12, 30);

        com.productivity.task.entity.Task task = new com.productivity.task.entity.Task();
        task.setId(7L);
        task.setName("Learn Mickey framework");

        com.productivity.task.entity.TaskTimeLog log1 = new com.productivity.task.entity.TaskTimeLog(
                task, today1200, today1200.plusMinutes(20), 1200L, "First session"
        );
        com.productivity.task.entity.TaskTimeLog log2 = new com.productivity.task.entity.TaskTimeLog(
                task, today1230, today1230.plusMinutes(10), 600L, "Second session"
        );

        TaskActivity act2 = new TaskActivity(7L, "Learn Mickey framework", 1L, "Daily Tasks", "#2563EB",
                Action.SESSION, TaskStatus.IN_PROGRESS, null, today1230.plusMinutes(10), "Second session");
        act2.setId(-100002L);
        act2.setSessionDuration(log2.getFormattedDuration());
        act2.setSessionStartedAt(log2.getStartedAt());
        act2.setSessions(List.of(log2));

        TaskActivity act1 = new TaskActivity(7L, "Learn Mickey framework", 1L, "Daily Tasks", "#2563EB",
                Action.SESSION, TaskStatus.IN_PROGRESS, null, today1200.plusMinutes(20), "First session");
        act1.setId(-100001L);
        act1.setSessionDuration(log1.getFormattedDuration());
        act1.setSessionStartedAt(log1.getStartedAt());
        act1.setSessions(List.of(log1));

        List<TaskActivity> grouped = controller.groupConsecutiveSessions(List.of(act2, act1));
        assertThat(grouped).hasSize(1);
        TaskActivity singleCard = grouped.get(0);
        assertThat(singleCard.getSessions()).containsExactly(log1, log2);
        assertThat(singleCard.getSessionDuration()).isEqualTo("30m");
        assertThat(singleCard.getSessionStartedAt()).isEqualTo(today1200);
    }

    @Test
    void deduplicatesTriggerAndAppStateChangesWhilePreservingRapidRoundTrips() {
        java.time.LocalDateTime t0 = java.time.LocalDateTime.now();
        TaskActivity triggerInProgress = new TaskActivity(8L, "Task", 1L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START, t0.plusNanos(500_000), null);
        triggerInProgress.setId(2L);
        TaskActivity appInProgress = new TaskActivity(8L, "Task", 1L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START, t0, null);
        appInProgress.setId(1L);
        appInProgress.setProgressUpdateId(42L);

        List<TaskActivity> deduped = controller.deduplicateActivities(List.of(triggerInProgress, appInProgress));
        assertThat(deduped).singleElement().satisfies(kept -> assertThat(kept.getProgressUpdateId()).isEqualTo(42L));

        TaskActivity blocked2 = new TaskActivity(9L, "Bounce", 1L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.BLOCKED, TaskStatus.IN_PROGRESS, t0.plusNanos(3_000_000), null);
        blocked2.setId(3L);
        TaskActivity backToInProgress = new TaskActivity(9L, "Bounce", 1L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.BLOCKED, t0.plusNanos(2_000_000), null);
        backToInProgress.setId(2L);
        TaskActivity blocked1 = new TaskActivity(9L, "Bounce", 1L, "Work", "#2563EB",
                Action.STATUS_CHANGED, TaskStatus.BLOCKED, TaskStatus.IN_PROGRESS, t0.plusNanos(1_000_000), null);
        blocked1.setId(1L);

        List<TaskActivity> roundTrip = controller.deduplicateActivities(List.of(blocked2, backToInProgress, blocked1));
        assertThat(roundTrip).hasSize(3);
    }

    @Test
    void paginatesLargeFeedsAndKeepsSelectedOlderEventVisible() {
        LocalDate today = LocalDate.now();
        List<TaskActivity> events = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) {
            TaskActivity item = new TaskActivity((long) (i + 1), "Task " + i, 10L, "Work", "#2563EB",
                    Action.CREATED, TaskStatus.YET_TO_START, null, today.atTime(12, 0).minusMinutes(i), null);
            item.setId((long) (1000 - i));
            events.add(item);
        }
        when(activity.search(any(), any(), any(), any())).thenReturn(events);

        var defaultPage = new ConcurrentModel();
        controller.history(null, null, null, null, null, null, null, "activity", "list", "newest", defaultPage);
        assertThat(defaultPage.getAttribute("visibleCount")).isEqualTo(50);
        assertThat(defaultPage.getAttribute("totalVisibleCount")).isEqualTo(60);
        assertThat(defaultPage.getAttribute("hasMoreActivities")).isEqualTo(true);
        assertThat(defaultPage.getAttribute("nextLimit")).isEqualTo(100);

        Long olderEventId = events.get(55).getId();
        var expandedPage = new ConcurrentModel();
        controller.history(null, null, null, null, null, null, olderEventId, "activity", "list", "newest", 50, expandedPage);
        assertThat(expandedPage.getAttribute("visibleCount")).isEqualTo(56);
        assertThat(expandedPage.getAttribute("selected")).isEqualTo(events.get(55));
        assertThat(expandedPage.getAttribute("hasMoreActivities")).isEqualTo(true);
    }

    @Test
    void restoredTaskIsNotMarkedDeletedInHistoryPanel() {
        LocalDate today = LocalDate.now();
        com.productivity.task.entity.Task task = new com.productivity.task.entity.Task();
        task.setId(42L);
        task.setName("Restored demo");

        TaskActivity restored = new TaskActivity(42L, "Restored demo", 10L, "Demo", "#2563EB",
                Action.RESTORED, TaskStatus.IN_PROGRESS, null, today.atTime(19, 12), null);
        restored.setId(726L);
        TaskActivity deleted = new TaskActivity(42L, "Restored demo", 10L, "Demo", "#2563EB",
                Action.DELETED, TaskStatus.IN_PROGRESS, null, today.atTime(19, 6), null);
        deleted.setId(725L);

        when(activity.search(any(), any(), any(), any())).thenReturn(List.of(restored, deleted));
        when(activity.findByTaskIdOrderByOccurredAtDescIdDesc(42L)).thenReturn(List.of(restored, deleted));
        when(tasks.findById(42L)).thenReturn(java.util.Optional.of(task));

        var model = new ConcurrentModel();
        controller.history(null, null, null, null, null, null, 726L, "activity", "list", "newest", model);

        assertThat(model.getAttribute("deleted")).isEqualTo(false);
        assertThat(model.getAttribute("task")).isEqualTo(task);
    }
}
