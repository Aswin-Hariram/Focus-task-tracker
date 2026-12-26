package com.productivity.app;

import com.productivity.app.security.ExistingWorkspaceFixture;
import com.productivity.category.entity.Category;
import com.productivity.category.repository.CategoryRepository;
import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TimerInterval;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.repository.TaskIterationRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.storage.default-location=",
        "spring.datasource.url=jdbc:h2:mem:productivity-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.seed-demo-data=false",
        "app.storage.root=target/test-storage",
        "app.security.csrf.enabled=false",
        "app.security.rate-limit.enabled=false"
})
class ProductivityApplicationTest extends ExistingWorkspaceFixture {
    @Autowired MockMvc mvc;
    @Autowired CategoryRepository categories;
    @Autowired TaskRepository tasks;
    @Autowired com.productivity.task.service.TaskService taskService;
    @Autowired TaskActivityRepository activity;
    @Autowired ProgressUpdateRepository updates;
    @Autowired AttachmentRepository attachments;
    @Autowired ReferenceLinkRepository links;
    @Autowired TaskTimeLogRepository timeLogs;
    @Autowired TaskIterationRepository iterations;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.productivity.attachment.service.AttachmentService attachmentService;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Autowired(required = false) org.springframework.context.ApplicationContext applicationContext;

    private boolean hasBoard() {
        return applicationContext != null && applicationContext.containsBean("boardController");
    }

    private Category category;

    @BeforeEach
    void setup() {
        jdbc.update("delete from deleted_tasks");
        attachments.deleteAll();
        links.deleteAll();
        updates.deleteAll();
        timeLogs.deleteAll();
        tasks.deleteAll();
        activity.deleteAllInBatch();
        categories.deleteAll();
        category = new Category();
        category.setName("Work");
        category.setColor("#2563EB");
        category = categories.save(category);
    }

    @Test
    void initialInProgressActivityIsRecordedAndBackfilledWithoutDuplicates() {
        Task draft = new Task();
        draft.setName("Started at creation");
        draft.setCategory(category);
        draft.setPlannedDate(LocalDate.now());
        draft.setStatus(TaskStatus.IN_PROGRESS);
        Task active = taskService.save(draft);
        Task completed = createTask("Completed directly", TaskStatus.COMPLETED);
        Task pending = createTask("Still waiting", TaskStatus.YET_TO_START);

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(active.getId()))
                .extracting(TaskActivity::getAction)
                .containsExactly(TaskActivity.Action.STATUS_CHANGED, TaskActivity.Action.CREATED);
        jdbc.update("delete from task_activity where task_id = ? and action = 'STATUS_CHANGED'", active.getId());

        var migration = new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V30__backfill_in_progress_activity.sql"));
        migration.execute(jdbc.getDataSource());
        migration.execute(jdbc.getDataSource());

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(active.getId()))
                .extracting(TaskActivity::getAction)
                .containsExactly(TaskActivity.Action.STATUS_CHANGED, TaskActivity.Action.CREATED);
        for (Task task : List.of(completed, pending)) {
            assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                    .noneMatch(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED
                            && event.getStatus() == TaskStatus.IN_PROGRESS);
        }
    }

    @Test
    void workSessionsBackfillMissingInProgressTimelineEntries() throws Exception {
        Task completed = createTask("Completed with recorded work", TaskStatus.COMPLETED);
        Task alreadyStarted = createTask("Existing start milestone", TaskStatus.IN_PROGRESS);
        Task completedDirectly = createTask("Completed without recorded work", TaskStatus.COMPLETED);
        LocalDateTime firstStart = LocalDateTime.now().withNano(0).plusMinutes(1);
        LocalDateTime secondStart = firstStart.plusHours(1);
        completed.setCompletedAt(secondStart.plusHours(1));
        completed = tasks.save(completed);
        timeLogs.save(new TaskTimeLog(completed, secondStart, secondStart.plusHours(1), 3600, null));
        timeLogs.save(new TaskTimeLog(completed, firstStart, firstStart.plusMinutes(30), 1800, "Reviewed the import validator."));
        timeLogs.save(new TaskTimeLog(alreadyStarted, firstStart, firstStart.plusMinutes(30), 1800, null));
        LocalDateTime existingStart = firstStart.minusSeconds(5);
        activity.save(new TaskActivity(alreadyStarted.getId(), alreadyStarted.getName(), category.getId(),
                category.getName(), category.getColor(), TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                TaskStatus.YET_TO_START, existingStart, null));

        var migration = new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource(
                        "db/migration/V31__backfill_in_progress_from_work_sessions.sql"));
        migration.execute(jdbc.getDataSource());
        migration.execute(jdbc.getDataSource());
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource(
                        "db/migration/V32__describe_recovered_in_progress_activity.sql")).execute(jdbc.getDataSource());

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(completed.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED
                        && event.getStatus() == TaskStatus.IN_PROGRESS)
                .extracting(TaskActivity::getOccurredAt).containsExactly(firstStart);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(alreadyStarted.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED
                        && event.getStatus() == TaskStatus.IN_PROGRESS)
                .extracting(TaskActivity::getOccurredAt).containsExactly(existingStart);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(completedDirectly.getId()))
                .noneMatch(event -> event.getStatus() == TaskStatus.IN_PROGRESS);
        mvc.perform(get("/tasks/{id}", completed.getId())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "data-timeline-status=\"COMPLETED\"", "data-timeline-status=\"IN_PROGRESS\"",
                        "Started work on Completed with recorded work.", "Reviewed the import validator.", "Task created")));
    }

    @Test
    void dashboardAndMainViewsRender() throws Exception {
        createTask("Prepare test report", TaskStatus.IN_PROGRESS);

        mvc.perform(get("/dashboard")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Prepare test report")));
        if (hasBoard()) {
            mvc.perform(get("/board")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Daily board")));
        }
        mvc.perform(get("/analytics")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Task status")));
        mvc.perform(get("/overdue")).andExpect(status().isOk());
        mvc.perform(get("/history")).andExpect(status().isOk());
    }

    @Test
    void maintenanceRouteRedirectsToMaintenancePageWithoutAuthentication() throws Exception {
        mvc.perform(get("/maintenance"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/maintenance.html"));
    }

    @Test
    void dashboardRedesignComponentsRender() throws Exception {
        createTask("Complete quarterly audit", TaskStatus.IN_PROGRESS);

        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("topbar-search")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("⌘ K")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("id=\"openSignOut\""))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("greeting-banner")))
                .andExpect(result -> assertThat(String.valueOf(result.getModelAndView().getModel().get("greeting")))
                        .matches("Good (Morning|Afternoon|Evening)! 👋"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("landscape-svg")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/images/dashboard-banner.svg")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/images/dashboard-banner-dark.svg")))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("<span class=\"greeting-title\">" + result.getModelAndView().getModel().get("greeting") + "</span>"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("week-strip-card")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("week-strip-following")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("is-today")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Tasks today")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("In progress")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Completed")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Overdue")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Today’s work")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("work-filter-tabs"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-dashboard-toggle-status")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Complete quarterly audit")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Completion rate")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("overdue-clear-badge")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("No tasks are overdue.")));
    }

    @Test
    void settingsShowsSignOutConfirmation() throws Exception {
        String html = mvc.perform(get("/settings"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"openSignOut\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"signOutDialog\"")))
                .andReturn().getResponse().getContentAsString();

        assertThat(html)
                .contains("href=\"#sign-out\"", "id=\"sign-out\"");
        assertThat(html.indexOf("href=\"#reset\""))
                .isLessThan(html.indexOf("href=\"#sign-out\""));
        assertThat(html.indexOf("id=\"reset\""))
                .isLessThan(html.indexOf("id=\"sign-out\""));
        assertThat(html.indexOf("id=\"sign-out\""))
                .isLessThan(html.indexOf("id=\"openSignOut\""));
        assertThat(html)
                .contains("<use href=\"/images/icons.svg?v=7#sign-out\"");
    }

    @Test
    void dashboardShowsSelectedDateTasksInOneTable() throws Exception {
        LocalDate today = LocalDate.now();
        createTask("Waiting to start", TaskStatus.YET_TO_START);
        createTask("Underway today", TaskStatus.IN_PROGRESS);
        createTask("Waiting on a dependency", TaskStatus.BLOCKED);

        Task completedToday = createTask("Finished today", TaskStatus.COMPLETED);
        completedToday.setPlannedDate(today.minusDays(1));
        completedToday.setCompletedAt(today.atStartOfDay());
        tasks.save(completedToday);

        Task plannedTomorrow = createTask("Tomorrow only", TaskStatus.YET_TO_START);
        plannedTomorrow.setPlannedDate(today.plusDays(1));
        tasks.save(plannedTomorrow);

        String html = mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        int tableStart = html.indexOf("<table", html.indexOf("id=\"dashboardTaskList\""));
        int tableEnd = html.indexOf("</table>", tableStart);
        String table = html.substring(tableStart, tableEnd);
        assertThat(table)
                .contains("data-resizable-columns=\"dashboard-tasks\"", ">Status</th>", ">Priority</th>",
                        ">Time spent</th>", ">Due date</th>", "Waiting to start", "Underway today",
                        "Finished today", "status-YET_TO_START",
                        "status-IN_PROGRESS", "status-COMPLETED");
        assertThat(html).doesNotContain("data-status-group", "Tomorrow only");
    }

    @Test
    void dashboardCardsNavigateToCorrectPageWithCorrectFilter() throws Exception {
        LocalDate today = LocalDate.now();
        LocalDate customDate = today.plusDays(3);

        createTask("Today planned task", TaskStatus.YET_TO_START);
        createTask("Active in-progress task", TaskStatus.IN_PROGRESS);
        Task completedTask = createTask("Finished task", TaskStatus.COMPLETED);
        completedTask.setCompletedAt(today.atStartOfDay());
        tasks.save(completedTask);
        Task earlierCompletion = createTask("Finished on a different day", TaskStatus.COMPLETED);
        earlierCompletion.setPlannedDate(today);
        earlierCompletion.setCompletedAt(today.minusDays(1).atStartOfDay());
        tasks.save(earlierCompletion);

        Task customDateTask = new Task();
        customDateTask.setName("Custom date planned task");
        customDateTask.setDescription("Task for custom date");
        customDateTask.setCategory(category);
        customDateTask.setPlannedDate(customDate);
        customDateTask.setPriority(Priority.MEDIUM);
        customDateTask.setStatus(TaskStatus.YET_TO_START);
        tasks.save(customDateTask);

        // 1. Verify default /dashboard card links and filters
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"#dashboard-work-heading\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/tasks?status=IN_PROGRESS\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/dashboard?date=" + today + "&amp;completedOnly=true#dashboard-work-heading\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/overdue\"")));

        // 2. Verify selecting custom date updates "Tasks for <date>" card link to that date
        mvc.perform(get("/dashboard").param("date", customDate.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"#dashboard-work-heading\"")));

        // 3. Verify navigating to the filtered tasks pages works correctly
        mvc.perform(get("/tasks").param("from", today.toString()).param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Today planned task")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Custom date planned task"))));

        mvc.perform(get("/tasks").param("status", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Active in-progress task")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Finished task"))));

        var completedView = org.jsoup.Jsoup.parse(mvc.perform(get("/dashboard")
                        .param("date", today.toString()).param("completedOnly", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(completedView.select(".metric-card-green .metric-card-value").text()).isEqualTo("1");
        assertThat(completedView.select("#dashboardTaskList tbody tr")).hasSize(1);
        assertThat(completedView.select("#dashboardTaskList tbody").text()).contains("Finished task");
        assertThat(completedView.select(".todays-work-header a").attr("href"))
                .isEqualTo("/dashboard?date=" + today + "#dashboard-work-heading");
    }

    @Test
    void dashboardDateNavigationAndCalendarArrows() throws Exception {
        LocalDate customDate = LocalDate.now().plusDays(4);
        Task futureTask = new Task();
        futureTask.setName("Future milestone review");
        futureTask.setDescription("Review milestone roadmap for selected date");
        futureTask.setCategory(category);
        futureTask.setPlannedDate(customDate);
        futureTask.setDeadline(customDate.plusDays(1));
        futureTask.setPriority(Priority.HIGH);
        futureTask.setStatus(TaskStatus.IN_PROGRESS);
        tasks.save(futureTask);

        // 1. Verify default /dashboard has calendar arrows and date links pointing to /dashboard, NOT /board
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/dashboard?date=")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"dashboardMonthPicker\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("week-nav-btn\" href=\"/board"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("week-day-number\" href=\"/board"))));

        // 2. Navigate to /dashboard for custom date
        mvc.perform(get("/dashboard").param("date", customDate.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("prevMonthDate", customDate.withDayOfMonth(1).minusMonths(1)))
                .andExpect(model().attribute("nextMonthDate", customDate.withDayOfMonth(1).plusMonths(1)))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Previous month\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Next month\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("is-selected")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Future milestone review")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/dashboard?date=")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Today")));

        mvc.perform(get("/dashboard").param("month", "2").param("year", "2028"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard?date=2028-02-01"));
    }

    @Test
    void instructionsRenderPlatformTabs() throws Exception {
        String html = mvc.perform(get("/instructions"))
                .andExpect(status().isOk())
                .andExpect(view().name("instructions"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("href=\"/instructions\"", "aria-current=\"page\"", "href=\"/settings\"");
        for (String platform : List.of("windows", "mac", "linux")) {
            assertThat(html)
                    .contains("data-bs-target=\"#" + platform + "-setup\"")
                    .contains("aria-labelledby=\"" + platform + "-tab\"");
        }
        assertThat(html).contains("instructions.css", "Add progress update");
    }

    @Test
    void packagedInstallOffersReleaseDownloadsAndDisablesSourceUpdates() throws Exception {
        String previous = System.getProperty("focus.packaged");
        System.setProperty("focus.packaged", "true");
        try {
            mvc.perform(get("/settings"))
                    .andExpect(status().isOk())
                    .andExpect(model().attribute("focusUpdateSupported", false));
            String instructions = mvc.perform(get("/instructions"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(instructions).contains("/releases/latest")
                    .doesNotContain("focus.bat update", "./focus.sh update", "git pull --ff-only");
        } finally {
            if (previous == null) System.clearProperty("focus.packaged");
            else System.setProperty("focus.packaged", previous);
        }
    }

    @Test
    void themeToggleAndScriptArePresentInLayout() throws Exception {
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-theme-toggle")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("focus-theme")));

        String settingsHtml = mvc.perform(get("/settings"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Color Theme")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-theme-set=\"dark\"")))
                .andReturn().getResponse().getContentAsString();

        assertThat(settingsHtml).contains("<a href=\"#general\" aria-current=\"location\">");
        assertThat(settingsHtml).contains("link.pathname === window.location.pathname && link.hash === hash");
        assertThat(settingsHtml.indexOf("id=\"application\""))
                .isLessThan(settingsHtml.indexOf("id=\"appearance\""));
        assertThat(settingsHtml.indexOf("id=\"appearance\""))
                .isLessThan(settingsHtml.indexOf("id=\"reset\""));
    }

    @Test
    void viewsIncludeModularCssAndJs() throws Exception {
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("datepicker.css")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("datepicker.js")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/css/board.css"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/css/analytics.css"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/js/analytics.js"))));

        for (String asset : List.of("/css/datepicker.css", "/js/datepicker.js", "/css/analytics.css",
                "/js/analytics.js", "/css/categories.css", "/js/categories.js", "/css/history.css",
                "/images/history-banner.svg", "/images/history-banner-dark.svg", "/css/overdue.css",
                "/js/overdue.js", "/css/trash.css", "/images/trash-banner-wave.svg",
                "/images/trash-banner-wave-dark.svg", "/images/trash-banner-dark.svg",
                "/css/settings.css", "/images/workspace-banner.svg", "/images/workspace-banner-dark.svg",
                "/images/data-backup-banner.svg", "/images/data-backup-banner-dark.svg",
                "/images/download-backup-illustration.svg", "/images/download-backup-illustration-dark.svg",
                "/images/settings-banner.svg", "/images/settings-banner-dark.svg",
                "/images/sign-out-illustration.svg", "/images/sign-out-illustration-dark.svg",
                "/images/backup-progress-banner.svg", "/images/backup-progress-banner-dark.svg")) {
            mvc.perform(get(asset)).andExpect(status().isOk());
        }

        if (hasBoard()) {
            mvc.perform(get("/css/board.css")).andExpect(status().isOk());
            mvc.perform(get("/js/board.js")).andExpect(status().isOk());
            mvc.perform(get("/board"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("board.css")))
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("board.js")));
        }

        mvc.perform(get("/analytics"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("analytics.css")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("analytics.js")));

        mvc.perform(get("/categories"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("categories.css")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("categories.js")));

        mvc.perform(get("/history"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history.css")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history.js")));

        mvc.perform(get("/overdue"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("overdue.css")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("overdue.js")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Overdue Tasks")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("overdue-banner"))));
    }

    @Test
    void boardRedesignComponentsRender() throws Exception {
        if (!hasBoard()) return;
        createTask("Architecture task", TaskStatus.YET_TO_START);
        createTask("Feature task", TaskStatus.IN_PROGRESS);
        createTask("Release task", TaskStatus.COMPLETED);

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("board-banner"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Daily board")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-labelledby=\"boardTimerTitle\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Active timers (0)")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Completed")))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder("id=\"boardTimerCandidateDropdown\"", "Add task to timer", "id=\"boardTimerCandidateMenu\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("board-controls-toolbar")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("category-select")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("date-strip-nav")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Board date\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("kanban")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("column-yet-to-start")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("column-in-progress")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("column-completed")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Add task to Yet to start\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Add task to In progress\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Add task to Completed\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Architecture task")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Feature task")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Release task")));

        LocalDate planned = LocalDate.now().plusDays(2);
        mvc.perform(get("/tasks/new").param("status", "IN_PROGRESS")
                        .param("plannedDate", planned.toString()).param("category", category.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("taskForm", org.hamcrest.Matchers.hasProperty("status", org.hamcrest.Matchers.is(TaskStatus.YET_TO_START))))
                .andExpect(model().attribute("taskForm", org.hamcrest.Matchers.hasProperty("plannedDate", org.hamcrest.Matchers.is(planned))))
                .andExpect(model().attribute("taskForm", org.hamcrest.Matchers.hasProperty("categoryId", org.hamcrest.Matchers.is(category.getId()))));
    }

    @Test
    void notFoundReturnsCustom404PageForMissingUrl() throws Exception {
        mvc.perform(get("/non-existent-endpoint-xyz"))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("404 · Not Found")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Page or Record Not Found")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Go to Dashboard")));
    }

    @Test
    void notFoundReturnsCustom404PageForMissingTask() throws Exception {
        mvc.perform(get("/tasks/999999"))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("404 · Not Found")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Task not found")));
    }

    @Test
    void newTaskUsesHtmlCompatibleIsoDate() throws Exception {
        String html = mvc.perform(get("/tasks/new"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "task-editor-create", "Task details", "Supporting Materials", "taskEditorDropzone", "taskEditorAddLink")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "value=\"" + LocalDate.now() + "\"")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain("id=\"status\"", "id=\"completionNote\"", "Completion note");
    }

    @Test
    void taskLifecyclePersistsAndRedirectsToDetails() throws Exception {
        mvc.perform(post("/tasks/save")
                        .param("name", "Ship release notes")
                        .param("description", "Document the changes included in the release.")
                        .param("plannedDate", LocalDate.now().toString())
                        .param("deadline", LocalDate.now().plusDays(1).toString())
                        .param("status", "COMPLETED")
                        .param("completionNote", "Should be ignored on create")
                        .param("priority", "HIGH")
                        .param("categoryId", category.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/tasks/*"));

        Task saved = tasks.findAll().get(0);
        assertThat(saved.getName()).isEqualTo("Ship release notes");
        assertThat(saved.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
        assertThat(saved.getCompletionNote()).isNull();

        mvc.perform(post("/tasks/{id}/status", saved.getId()).param("status", "COMPLETED").param("completionNote", "Published with the release."))
                .andExpect(status().is3xxRedirection());

        Task completed = tasks.findById(saved.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.getCompletedAt()).isNotNull();

        assertThat(completed.getCompletionNote()).isEqualTo("Published with the release.");

        mvc.perform(get("/tasks/{id}/edit", completed.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "task-editor-hero", "Edit task", "Task details", "Ship release notes",
                        "id=\"status\"", "id=\"completionNote\"", "Published with the release.",
                        "Supporting Materials", "Save changes")));

        mvc.perform(get("/tasks/{id}", completed.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("task-detail.css")))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "task-detail-toolbar", "task-detail-breadcrumb",
                        "Progress timeline", "Marked as completed", "Task created")));
    }

    @Test
    void invalidTaskReturnsFormWithUsefulValidation() throws Exception {
        mvc.perform(post("/tasks/save").param("name", "").param("status", "YET_TO_START").param("priority", "MEDIUM"))
                .andExpect(status().isOk())
                .andExpect(view().name("tasks/form"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Enter a task name")));
    }

    @Test
    void analyticsCustomPeriodUsesPlannedDates() throws Exception {
        LocalDate today = LocalDate.now();
        Task completed = createTask("Complete report", TaskStatus.COMPLETED);
        completed.setCompletedAt(today.atStartOfDay());
        tasks.save(completed);
        Task earlier = createTask("Earlier planned work", TaskStatus.YET_TO_START);
        earlier.setPlannedDate(today.minusDays(1));
        tasks.save(earlier);

        mvc.perform(get("/analytics").param("period", "custom").param("view", "Tasks")
                        .param("from", today.toString()).param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("1 of 1 planned tasks are complete (100%).")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("100% (1)")));

        mvc.perform(get("/analytics").param("period", "custom")
                        .param("from", today.toString()).param("to", today.minusDays(1).toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Choose a start and end date in order")));
    }

    @Test
    void analyticsTasksIncludesPastIterations() throws Exception {
        LocalDate today = LocalDate.now();
        Task task = createTask("Recurring report", TaskStatus.YET_TO_START);
        task.setIteration(2);
        tasks.save(task);

        TaskIteration past = new TaskIteration();
        past.setTask(task);
        past.setStartedAt(today.atStartOfDay());
        past.setPlannedDate(today);
        past.setCompletedAt(today.atStartOfDay().plusHours(1));
        iterations.save(past);

        mvc.perform(get("/analytics").param("period", "custom").param("view", "Tasks")
                        .param("from", today.toString()).param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("1 of 2 planned tasks are complete (50%).")));
    }

    @Test
    void analyticsCategoriesRendersLoggedTimeAndPriorPeriodComparison() throws Exception {
        LocalDate today = LocalDate.now();
        category.setIcon("development");
        categories.save(category);
        Task task = createTask("Category analytics timer", TaskStatus.IN_PROGRESS);
        timeLogs.save(new TaskTimeLog(task, today.atTime(9, 0), today.atTime(9, 20), 1200, null));
        LocalDate previous = today.minusDays(1);
        timeLogs.save(new TaskTimeLog(task, previous.atTime(9, 0), previous.atTime(9, 10), 600, null));

        mvc.perform(get("/analytics").param("view", "Categories").param("period", "custom")
                        .param("from", today.toString()).param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Work by category")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Category trend")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Category focus (time share)")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Category comparison")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("category-icons.svg#development")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-category-seconds=\"1200\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("+100%")));
    }

    @Test
    void analyticsWorkSessionsRendersChartsAndRecentLoggedWork() throws Exception {
        LocalDate today = LocalDate.now();
        Task task = createTask("Review work session chart", TaskStatus.IN_PROGRESS);
        timeLogs.save(new TaskTimeLog(task, today.atTime(9, 0), today.atTime(9, 20), 1200, null));

        mvc.perform(get("/analytics").param("period", "year").param("view", "Work sessions"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Avg. session length")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Work sessions over time")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-plot-series=\"activities\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-plot-series=\"seconds\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Session distribution")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Session activity by day")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Focus pattern")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-seconds=\"1200\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Review work session chart")));
    }

    @Test
    void csvExportsIncludeTaskDetailsAndKeepReportFilters() throws Exception {
        Task task = createTask("Close monthly accounts", TaskStatus.COMPLETED);
        task.setCompletedAt(LocalDateTime.now());
        task.setDescription("Reconcile the ledger");
        addTimerAndIterationHistory(task);
        Task open = createTask("Reconcile next month", TaskStatus.IN_PROGRESS);
        open.setArchived(true);
        tasks.save(open);

        var update = new ProgressUpdate();
        update.setTask(task);
        update.setDescription("Reconciled the ledger");
        update.setReminder("Review the statement");
        update = updates.save(update);
        var event = new TaskActivity(task.getId(), task.getName(), category.getId(), category.getName(),
                category.getColor(), TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED, TaskStatus.IN_PROGRESS,
                task.getCompletedAt(), "Ledger closed");
        event.setProgressUpdateId(update.getId());
        activity.save(event);

        mvc.perform(multipart("/tasks/{taskId}/progress/{progressId}/attachments", task.getId(), update.getId())
                        .file(new MockMultipartFile("file", "statement.txt", "text/plain", "file contents".getBytes())))
                .andExpect(status().is3xxRedirection());
        var link = new ReferenceLink();
        link.setTaskId(task.getId());
        link.setProgressUpdateId(update.getId());
        link.setLabel("Statement reference");
        link.setUrl("https://example.com/statement");
        links.save(link);

        var details = org.hamcrest.Matchers.stringContainsInOrder("Progress updates,Timeline events,Iteration history,Time logs,Reference links,Attachments",
                "Close monthly accounts", "Reconcile the ledger", "Reconciled the ledger", "Review the statement",
                "Ledger closed", "First iteration", "Split session", "https://example.com/statement", "statement.txt");

        mvc.perform(get("/tasks/{id}/export", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(details));
        mvc.perform(get("/settings/data/tasks.csv"))
                .andExpect(status().isOk())
                .andExpect(content().string(details))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(open.getName())));
        mvc.perform(get("/analytics/export").param("query", "Close monthly"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(content().string(details))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(open.getName()))));

        try (var book = excelExport("/settings/data/tasks.xlsx")) {
            var sheet = book.getSheet("Tasks");
            var first = sheet.getRow(3);
            assertThat(first.getCell(0).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(task.getPlannedDate());
            assertThat(first.getCell(0).getCellStyle().getDataFormatString()).isEqualTo("dd mmm yyyy");
            assertThat(first.getCell(6).getNumericCellValue()).isCloseTo(3600.0 / 86_400,
                    org.assertj.core.data.Offset.offset(1e-10));
            assertThat(first.getCell(7).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(task.getCompletedAt().toLocalDate());
            assertThat(sheet.getRow(2).getCell(9).getStringCellValue()).isEqualTo("Completion Note");
            assertThat(sheet.getRow(2).getCell(10).getStringCellValue()).isEqualTo("Reference Link");
            assertThat(first.getCell(10).getHyperlink().getAddress()).isEqualTo("https://example.com/statement");
            assertThat(sheet.getRow(4).getCell(1).getStringCellValue()).isEqualTo(open.getName());
            assertThat(sheet.getRow(4).getCell(7).getCellType()).isEqualTo(org.apache.poi.ss.usermodel.CellType.BLANK);
            assertThat(sheet.getDataValidations()).hasSize(2);
            assertThat(sheet.getDataValidations().get(0).getValidationConstraint().getExplicitListValues())
                    .containsExactly("Yet to start", "In progress", "Completed", "Blocked");
            assertThat(sheet.getDataValidations().get(1).getValidationConstraint().getExplicitListValues())
                    .containsExactly("Low", "Medium", "High");
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            assertThat(sheet.getSheetConditionalFormatting().getNumConditionalFormattings()).isEqualTo(7);
            assertThat(sheet.getSheetConditionalFormatting().getConditionalFormattingAt(6).getRule(0).getFormula1())
                    .isEqualTo("AND(ISNUMBER($E4),$E4<TODAY(),$D4<>\"Completed\",$D4<>\"Blocked\",$M4<>TRUE)");
            assertThat(sheet.getTables()).hasSize(1);
            assertThat(sheet.getTables().get(0).getCTTable().getAutoFilter().getRef()).isEqualTo("A3:X5");
            assertThat(book.getSheet("Progress Updates").getRow(3).getCell(5).getStringCellValue()).isEqualTo("Reconciled the ledger");
            assertThat(book.getSheet("Timeline").getRow(3).getCell(7).getStringCellValue()).isEqualTo("Ledger closed");
            assertThat(book.getSheet("Iterations").getRow(3).getCell(5).getStringCellValue()).isEqualTo("First iteration");
            assertThat(book.getSheet("Time Logs").getRow(3).getCell(6).getStringCellValue()).isEqualTo("Split session");
            assertThat(book.getSheet("Daily Time").getLastRowNum()).isEqualTo(5);
            assertThat(book.getSheet("Reference Links").getRow(3).getCell(5).getHyperlink().getAddress())
                    .isEqualTo("https://example.com/statement");
            assertThat(book.getSheet("Attachments").getRow(3).getCell(4).getStringCellValue()).isEqualTo("statement.txt");
        }
        try (var book = excelExport("/tasks/" + task.getId() + "/export.xlsx")) {
            assertThat(book.getSheet("Tasks").getLastRowNum()).isEqualTo(3);
        }
        try (var book = excelExport("/analytics/export.xlsx?query=Close%20monthly")) {
            assertThat(book.getSheet("Tasks").getLastRowNum()).isEqualTo(3);
            assertThat(book.getSheet("Tasks").getRow(3).getCell(1).getStringCellValue())
                    .isEqualTo(task.getName() + " (reopened)");
        }
    }

    private org.apache.poi.xssf.usermodel.XSSFWorkbook excelExport(String path) throws Exception {
        byte[] content = mvc.perform(get(java.net.URI.create(path)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.endsWith(".xlsx\"")))
                .andReturn().getResponse().getContentAsByteArray();
        return new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(content));
    }

    @Test
    void historyFiltersByCompletionDate() throws Exception {
        Task old = createTask("Older completed work", TaskStatus.COMPLETED);
        old.setCompletedAt(java.time.LocalDateTime.now().minusDays(10));
        tasks.save(old);
        Task recent = createTask("Recent completed work", TaskStatus.COMPLETED);
        recent.setCompletedAt(java.time.LocalDateTime.now());
        tasks.save(recent);
        for (Task task : java.util.List.of(old, recent)) {
            activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(), category.getName(),
                    category.getColor(), TaskActivity.Action.COMPLETED, task.getStatus(), TaskStatus.IN_PROGRESS,
                    task.getCompletedAt(), task.getCompletionNote()));
        }

        mvc.perform(get("/history").param("action", "COMPLETED").param("from", LocalDate.now().minusDays(1).toString()).param("to", LocalDate.now().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Recent completed work")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Older completed work"))));
    }

    @Test
    void historyPaginationPreservesEarlierDisclosureState() throws Exception {
        Task task = createTask("Older activity", TaskStatus.COMPLETED);
        activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(), category.getName(),
                category.getColor(), TaskActivity.Action.COMPLETED, task.getStatus(), TaskStatus.IN_PROGRESS,
                java.time.LocalDateTime.now().minusDays(10), null));

        for (int limit : new int[] {100, 150}) {
            String page = mvc.perform(get("/history").param("limit", Integer.toString(limit))
                            .param("earlierOpen", "true"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(page).containsPattern("<details class=\"history-earlier surface\"[^>]* open(?:=|[ >])");
        }

        String page = mvc.perform(get("/history").param("limit", "100").param("earlierOpen", "false"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("<details class=\"history-earlier surface\">");
    }

    @Test
    void historyCountsLoggedWorkByDay() throws Exception {
        LocalDate day = LocalDate.now().minusDays(2);
        Task task = createTask("Logged work", TaskStatus.IN_PROGRESS);
        TaskTimeLog log = new TaskTimeLog(task, day.atTime(23, 30), day.plusDays(1).atTime(0, 30), 3600, null);
        timeLogs.save(log);
        TaskTimeLog secondLog = new TaskTimeLog(task, day.atTime(14, 0), day.atTime(14, 15), 900, null);
        secondLog.setDailySeconds(Map.of(day, 900L));
        timeLogs.save(secondLog);
        Task parallel = createTask("Parallel timer", TaskStatus.IN_PROGRESS);
        TaskTimeLog overlapping = new TaskTimeLog(parallel, day.atTime(23, 40), day.plusDays(1).atTime(0, 15), 2100, null);
        overlapping.setDailySeconds(Map.of(day, 1200L, day.plusDays(1), 900L));
        overlapping.setTimerIntervals(List.of(new TimerInterval(
                overlapping.getStartedAt(), overlapping.getEndedAt())));
        timeLogs.save(overlapping);

        mvc.perform(get("/history"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("workedTime", "1h 15m"))
                .andExpect(model().attribute("workedDayCount", 2));
        mvc.perform(get("/history/work-summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.time").value("1h 15m"))
                .andExpect(jsonPath("$.days").value(2));
        mvc.perform(get("/history").param("from", day.toString()).param("to", day.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("workedTime", "45m"))
                .andExpect(model().attribute("workedDayCount", 1));

        LocalDate pausedDay = day.plusDays(2);
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerSessionStartedAt(pausedDay.atTime(9, 0));
        task.setTimerAccumulatedSeconds(149);
        task.setTimerDailySeconds(Map.of(pausedDay, 149L));
        tasks.save(task);
        mvc.perform(get("/history"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("workedTime", "1h 17m"))
                .andExpect(model().attribute("workedDayCount", 3));

        task.setTimerAccumulatedSeconds(0);
        task.setTimerDailySeconds(Map.of(pausedDay, 0L));
        tasks.save(task);
        mvc.perform(get("/history").param("from", pausedDay.toString()).param("to", pausedDay.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("workedTime", "0m"))
                .andExpect(model().attribute("workedDayCount", 0));
        mvc.perform(get("/history").param("query", "no matching tasks"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("workedTime", "0m"))
                .andExpect(model().attribute("workedDayCount", 0));
    }

    @Test
    void historyCountsTwoRunningTimersAsOneElapsedInterval() throws Exception {
        LocalDate day = LocalDate.now().minusDays(1);
        Task first = createTask("First running timer", TaskStatus.IN_PROGRESS);
        first.setTimerStatus(TaskTimerStatus.RUNNING);
        first.setTimerStartedAt(day.atTime(23, 0));
        tasks.save(first);
        Task second = createTask("Second running timer", TaskStatus.IN_PROGRESS);
        second.setTimerStatus(TaskTimerStatus.RUNNING);
        second.setTimerStartedAt(day.atTime(23, 30));
        tasks.save(second);

        mvc.perform(get("/history/work-summary").param("from", day.toString()).param("to", day.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.time").value("1h 0m"))
                .andExpect(jsonPath("$.days").value(1))
                .andExpect(jsonPath("$.running").value(true));
    }

    @Test
    void overdueViewExcludesCompletedTasksAndTasksWithoutDeadlines() throws Exception {
        Task overdue = createTask("Actually overdue", TaskStatus.IN_PROGRESS);
        overdue.setDeadline(LocalDate.now().minusDays(3));
        tasks.save(overdue);
        Task completed = createTask("Completed on time", TaskStatus.COMPLETED);
        completed.setDeadline(LocalDate.now().minusDays(3)); completed.setCompletedAt(java.time.LocalDateTime.now());
        tasks.save(completed);
        Task undated = createTask("No deadline", TaskStatus.IN_PROGRESS);
        undated.setDeadline(null); tasks.save(undated);

        mvc.perform(get("/overdue"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Actually overdue")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Completed on time"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("No deadline"))));
    }

    @Test
    void taskAndProgressAttachmentsCanBeUploadedAndDownloaded() throws Exception {
        Task task = createTask("Documented work", TaskStatus.IN_PROGRESS);
        ProgressUpdate update = new ProgressUpdate();
        update.setTask(task); update.setDescription("Prepared the first draft");
        update = updates.save(update);
        MockMultipartFile taskFile = new MockMultipartFile("file", "brief.txt", "text/plain", "task brief".getBytes());
        MockMultipartFile progressFile = new MockMultipartFile("file", "notes.txt", "text/plain", "progress notes".getBytes());

        mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(taskFile)).andExpect(status().is3xxRedirection());
        mvc.perform(multipart("/tasks/{taskId}/progress/{progressId}/attachments", task.getId(), update.getId()).file(progressFile))
                .andExpect(status().is3xxRedirection());

        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(task.getId())).hasSize(1);
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId())).hasSize(1);
        var saved = attachments.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId()).get(0);
        mvc.perform(get("/tasks/{taskId}/attachments/{attachmentId}", task.getId(), saved.getId()))
                .andExpect(status().isOk()).andExpect(content().bytes("progress notes".getBytes()));
        mvc.perform(get("/tasks/{taskId}/attachments/{attachmentId}", task.getId(), saved.getId()).param("preview", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline")))
                .andExpect(content().contentType("text/plain"));
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "Resources", "Files <span class=\"task-resource-count\">1</span>", "brief.txt", "Uploaded",
                        "Links <span class=\"task-resource-count\">0</span>")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Preview notes.txt\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Preview brief.txt\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Remove notes.txt\"")));

        mvc.perform(post("/tasks/{taskId}/attachments/{attachmentId}/delete", task.getId(), saved.getId()))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId())).isEmpty();
        assertThat(updates.findById(update.getId())).isPresent();
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(task.getId())).hasSize(1);
    }

    @Test
    void attachmentUploadPopupReceivesSuccessAndFailureResponses() throws Exception {
        Task task = createTask("Upload files", TaskStatus.IN_PROGRESS);
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<dialog id=\"uploadNotice\"")));

        var file = new MockMultipartFile("file", "notes.txt", "text/plain", "upload progress".getBytes());
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(file)
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Choose a file to upload"));
    }

    @Test
    void selectedFocusFolderStoresProgressMaterialsAndReconcilesDeletedFiles(@TempDir Path directory) throws Exception {
        Path config = Path.of("target/test-storage/focus-location/location.txt");
        try {
            mvc.perform(post("/settings/storage").param("folder", directory.toString()))
                    .andExpect(redirectedUrl("/settings"))
                    .andExpect(flash().attribute("success", "Focus storage folder saved."));
            mvc.perform(get("/settings")).andExpect(model().attribute("focusLocation", directory.toRealPath().toString()));

            Task task = createTask("Review notes", TaskStatus.IN_PROGRESS);
            MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain", "attachment content".getBytes());
            mvc.perform(multipart("/tasks/{id}/progress", task.getId()).file(file)
                            .param("description", "Reviewed the first draft")
                            .param("linkUrl", "https://example.com/review"))
                    .andExpect(status().is3xxRedirection());

            Path taskFolder = directory.resolve("focus/Review notes [" + task.getId() + "]");
            Path updateFolder;
            try (var folders = Files.list(taskFolder)) {
                updateFolder = folders.filter(folder -> folder.getFileName().toString().startsWith("Progress update - "))
                        .findFirst().orElseThrow();
            }
            assertThat(Files.readString(updateFolder.resolve("message.txt"))).contains("Reviewed the first draft");
            assertThat(Files.readString(taskFolder.resolve("timeline.txt"))).contains("Task created", "Reviewed the first draft");
            Path linkFile = updateFolder.resolve("links.txt");
            assertThat(Files.readString(linkFile)).contains("https://example.com/review");

            var attachment = attachments.findByTaskIdOrderByCreatedAtDesc(task.getId()).get(0);
            Path attachmentFile = updateFolder.resolve("attachments/" + attachment.getId() + " - notes.txt");
            assertThat(Files.readString(attachmentFile)).isEqualTo("attachment content");

            Files.move(directory.resolve("focus"), directory.resolve("previous-focus"));
            mvc.perform(get("/tasks/{id}", task.getId())).andExpect(status().isOk());
            assertThat(Files.readString(attachmentFile)).isEqualTo("attachment content");
            assertThat(Files.readString(linkFile)).contains("https://example.com/review");

            Files.delete(attachmentFile);
            Files.delete(linkFile);

            mvc.perform(get("/tasks/{id}/storage-materials", task.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.files").isEmpty())
                    .andExpect(jsonPath("$.links").isEmpty());
            mvc.perform(get("/tasks/{id}", task.getId()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("notes.txt"))));
            assertThat(attachments.findById(attachment.getId())).isEmpty();
            assertThat(links.findByTaskIdOrderByCreatedAtDesc(task.getId())).isEmpty();
            assertThat(Files.exists(attachmentFile)).isFalse();
            assertThat(Files.exists(linkFile)).isFalse();

            mvc.perform(post("/tasks/{id}/status", task.getId())
                            .param("status", "COMPLETED").param("completionNote", "Review delivered"))
                    .andExpect(status().is3xxRedirection());
            assertThat(Files.readString(taskFolder.resolve("timeline.txt")))
                    .contains("Task created", "Reviewed the first draft", "Review delivered");
        } finally {
            Files.deleteIfExists(config);
        }
    }

    @Test
    void fullBackupRestoresRecordsAndFiles() throws Exception {
        category.setIcon("documentation");
        categories.save(category);
        Task task = createTask("Backed up task", TaskStatus.IN_PROGRESS);
        addTimerAndIterationHistory(task);
        MockMultipartFile taskFile = new MockMultipartFile("file", "backup-note.txt", "text/plain", "keep me".getBytes());
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(taskFile)).andExpect(status().is3xxRedirection());

        MvcResult export = mvc.perform(get("/settings/data/backup"))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/zip"))
                .andReturn();
        MockMultipartFile archive = new MockMultipartFile("backup", "focus-backup.zip", "application/zip", export.getResponse().getContentAsByteArray());

        mvc.perform(multipart("/settings/data/restore").file(archive)).andExpect(status().is3xxRedirection());

        Task restored = tasks.findAll().stream().filter(item -> item.getName().equals("Backed up task")).findFirst().orElseThrow();
        assertTimerAndIterationHistory(restored);
        assertThat(categories.findByNameIgnoreCase(category.getName()).orElseThrow().getIcon()).isEqualTo("documentation");
        assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(restored.getId())).hasSize(1);
        var restoredFile = attachments.findByTaskIdOrderByCreatedAtDesc(restored.getId()).get(0);
        mvc.perform(get("/tasks/{taskId}/attachments/{attachmentId}", restored.getId(), restoredFile.getId()))
                .andExpect(status().isOk()).andExpect(content().bytes("keep me".getBytes()));
    }

    @Test
    void restoresVersionOneBackupWithDefaultTimerState() throws Exception {
        byte[] manifest = """
                {"version":1,"categories":[{"id":1,"name":"Legacy","color":"#2563EB","archived":false}],
                 "tasks":[{"id":1,"categoryId":1,"name":"Legacy task","plannedDate":"2026-06-30",
                           "status":"IN_PROGRESS","priority":"MEDIUM","iteration":1,"archived":false}],
                 "progressUpdates":[],"attachments":[],"links":[]}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("focus-backup.json"));
            zip.write(manifest);
            zip.closeEntry();
        }
        var archive = new MockMultipartFile("backup", "legacy.zip", "application/zip", bytes.toByteArray());

        mvc.perform(multipart("/settings/data/restore").file(archive))
                .andExpect(redirectedUrl("/settings"))
                .andExpect(flash().attributeExists("success"));

        assertThat(categories.findByNameIgnoreCase("Legacy").orElseThrow().getIconKey()).isEqualTo("tag");
        assertThat(tasks.findAll()).singleElement().satisfies(task -> {
            assertThat(task.getName()).isEqualTo("Legacy task");
            assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
            assertThat(task.getTotalTimeSpentSeconds()).isZero();
        });
    }

    @Test
    void backupRoundTripsAnAttachmentLargerThanTheFormerRestoreLimit() throws Exception {
        Task task = createTask("Large backup attachment", TaskStatus.IN_PROGRESS);
        var file = new MockMultipartFile("file", "large.bin", "application/octet-stream", new byte[]{1});
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(file)).andExpect(status().is3xxRedirection());

        var original = attachments.findByTaskIdOrderByCreatedAtDesc(task.getId()).get(0);
        Path attachmentDir = Path.of("target/test-storage/task-attachments");
        Path originalPath = attachmentDir.resolve(original.getStoredName());
        long size = 51L * 1024 * 1024;
        try (var contents = new java.io.RandomAccessFile(originalPath.toFile(), "rw")) {
            contents.setLength(size);
        }
        original.setSizeBytes(size);
        attachments.save(original);

        try {
            var response = mvc.perform(get("/settings/data/backup")).andExpect(status().isOk()).andReturn().getResponse();
            var archive = new MockMultipartFile("backup", "focus-backup.zip", "application/zip", response.getContentAsByteArray());
            mvc.perform(multipart("/settings/data/restore").file(archive))
                    .andExpect(flash().attributeExists("success"));
            var restored = attachments.findAll().get(0);
            assertThat(restored.getId()).isNotEqualTo(original.getId());
            assertThat(Files.size(attachmentDir.resolve(restored.getStoredName()))).isEqualTo(size);
        } finally {
            for (var attachment : attachments.findAll()) {
                Files.deleteIfExists(attachmentDir.resolve(attachment.getStoredName()));
            }
            Files.deleteIfExists(originalPath);
        }
    }

    @Test
    void categoryCreateAndEditLifecycle() throws Exception {
        mvc.perform(post("/categories")
                        .param("name", "Productivity")
                        .param("color", "#10B981").param("icon", "development"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/categories"));

        Category saved = categories.findByNameIgnoreCase("Productivity").orElseThrow();
        assertThat(saved.getColor()).isEqualTo("#10B981");
        assertThat(saved.getIcon()).isEqualTo("development");

        mvc.perform(get("/categories").param("edit", saved.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Productivity")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("category-icons.svg#development")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Search category icons")));

        mvc.perform(post("/categories")
                        .param("id", saved.getId().toString())
                        .param("name", "Deep Work")
                        .param("color", "#6366F1").param("icon", "focus"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/categories"));

        Category updated = categories.findById(saved.getId()).orElseThrow();
        assertThat(updated.getName()).isEqualTo("Deep Work");
        assertThat(updated.getColor()).isEqualTo("#6366F1");
        assertThat(updated.getIcon()).isEqualTo("focus");

        mvc.perform(post("/categories").param("name", "Unknown icon")
                        .param("color", "#6366F1").param("icon", "not-in-pack"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Choose an icon from the category icon pack")));
        assertThat(categories.findByNameIgnoreCase("Unknown icon")).isEmpty();
    }

    @Test
    void categoriesSearchPaginatesAndOnlyDeletesUnusedCategories() throws Exception {
        for (int index = 1; index <= 7; index++) {
            Category entry = new Category();
            entry.setName("Engineering " + index);
            categories.save(entry);
        }
        var unused = categories.findByNameIgnoreCase("Engineering 7").orElseThrow();
        createTask("Category still in use", TaskStatus.IN_PROGRESS);

        mvc.perform(get("/categories").param("query", "engineering").param("view", "grid").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Showing 7–7 of 7 categories")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Engineering 7")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Engineering 1"))));

        mvc.perform(get("/categories").param("filter", "active").param("query", "engineering")
                        .param("sort", "desc").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-sort=\"descending\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Select all categories on this page")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Actions for Engineering 1")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Actions for Engineering 7"))));

        mvc.perform(get("/categories").param("create", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("category-dialog")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("All (50)")));

        mvc.perform(post("/categories/{id}/delete", category.getId()))
                .andExpect(redirectedUrl("/categories")).andExpect(flash().attributeExists("error"));
        assertThat(categories.findById(category.getId())).isPresent();

        mvc.perform(post("/categories/{id}/delete", unused.getId()))
                .andExpect(redirectedUrl("/categories")).andExpect(flash().attributeExists("success"));
        assertThat(categories.findById(unused.getId())).isEmpty();
    }

    @Test
    void taskSearchWithStatusAndPriorityFilters() throws Exception {
        Task t1 = createTask("Important In-Progress Task", TaskStatus.IN_PROGRESS);
        t1.setPriority(Priority.HIGH);
        tasks.save(t1);

        Task t2 = createTask("Low Priority Completed Task", TaskStatus.COMPLETED);
        t2.setPriority(Priority.LOW);
        t2.setCompletedAt(LocalDate.of(2026, 12, 4).atTime(9, 0));
        tasks.save(t2);

        mvc.perform(get("/tasks")
                        .param("status", "IN_PROGRESS")
                        .param("priority", "HIGH"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Important In-Progress Task")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("datetime=\"2026-12-04\""))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Low Priority Completed Task"))));

        String completedPage = mvc.perform(get("/tasks").param("status", "COMPLETED"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(completedPage).contains(">Completed date</span>", "datetime=\"2026-12-04\">4 Dec 2026</time>");
    }

    @Test
    void taskColumnArrowsToggleOrderAndKeepFilters() throws Exception {
        createTask("Arrow fixture Beta", TaskStatus.IN_PROGRESS);
        createTask("Arrow fixture Alpha", TaskStatus.IN_PROGRESS);
        for (String column : List.of("name", "category", "status", "priority", "time", "planned", "completed")) {
            for (String direction : List.of("asc", "desc")) {
                var response = mvc.perform(get("/tasks").param("query", "Arrow fixture")
                                .param("sort", column + "-" + direction))
                        .andExpect(status().isOk()).andReturn().getResponse();
                var page = org.jsoup.Jsoup.parse(response.getContentAsString());
                var heading = page.selectFirst("th[aria-sort]");
                assertThat(heading.attr("aria-sort")).isEqualTo(direction.equals("asc") ? "ascending" : "descending");
                assertThat(heading.selectFirst("a").attr("href"))
                        .contains("query=Arrow", "sort=" + column + (direction.equals("asc") ? "-desc" : "-asc"));
                assertThat(heading.select("a span").last().text())
                        .isEqualTo(direction.equals("asc") ? "↑" : "↓");
                if (column.equals("name")) {
                    assertThat(page.select("tbody .tasks-title").eachText()).containsExactly(
                            direction.equals("asc") ? "Arrow fixture Alpha" : "Arrow fixture Beta",
                            direction.equals("asc") ? "Arrow fixture Beta" : "Arrow fixture Alpha");
                }
            }
        }
    }

    @Test
    void taskListPaginatesSortedResultsAndPreservesFilters() throws Exception {
        for (int day = 1; day <= 26; day++) {
            Task task = createTask("Pagination fixture " + day, TaskStatus.IN_PROGRESS);
            task.setDeadline(LocalDate.of(2030, 1, day));
            tasks.save(task);
        }

        mvc.perform(get("/tasks")
                        .param("query", "Pagination fixture")
                        .param("status", "IN_PROGRESS")
                        .param("sort", "due-desc")
                        .param("size", "25")
                        .param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Showing 26–26 of 26 tasks")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Pagination fixture 1")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Pagination fixture 26"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"tasksFiltersForm\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"tasksFiltersQuery\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("sort=due-desc&amp;size=25&amp;page=1")));

        mvc.perform(get("/tasks")
                        .param("query", "Pagination fixture")
                        .param("status", "IN_PROGRESS")
                        .param("sort", "due-desc")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("pageSize", 10))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Showing 1–10 of 26 tasks")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("sort=due-desc&amp;size=10&amp;page=2")));

        for (int size : List.of(50, 100)) {
            mvc.perform(get("/tasks").param("query", "Pagination fixture").param("size", String.valueOf(size)))
                    .andExpect(status().isOk())
                    .andExpect(model().attribute("pageSize", size))
                    .andExpect(model().attribute("lastResult", 26));
        }
        String html = mvc.perform(get("/tasks").param("query", "Pagination fixture").param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("pageSize", 500))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Showing 1–26 of 26 tasks").doesNotContain("474 blank");
        int bodyStart = html.indexOf("<tbody", html.indexOf("data-resizable-columns=\"tasks\""));
        String tableBody = html.substring(bodyStart, html.indexOf("</tbody>", bodyStart));
        assertThat(org.springframework.util.StringUtils.countOccurrencesOf(tableBody, "<tr")).isEqualTo(26);

        mvc.perform(get("/tasks").param("query", "Pagination fixture missing").param("size", "500"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("pageSize", 500))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("No matching tasks")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("data-resizable-columns=\"tasks\""))));

        mvc.perform(get("/tasks").param("query", "Pagination fixture").param("size", "1000"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("pageSize", 25))
                .andExpect(model().attribute("lastResult", 25));
    }

    @Test
    void taskCreationWithInitialAttachmentAndLink() throws Exception {
        MockMultipartFile file = new MockMultipartFile("attachment", "spec.txt", "text/plain", "specification".getBytes());

        mvc.perform(multipart("/tasks/save")
                        .file(file)
                        .param("name", "Task With Supporting Materials")
                        .param("plannedDate", LocalDate.now().toString())
                        .param("status", "YET_TO_START")
                        .param("priority", "HIGH")
                        .param("categoryId", category.getId().toString())
                        .param("linkLabel", "Antigravity")
                        .param("linkUrl", "https://antigravity.google.com"))
                .andExpect(status().is3xxRedirection());

        Task created = tasks.findAll().stream().filter(t -> t.getName().equals("Task With Supporting Materials")).findFirst().orElseThrow();
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(created.getId())).hasSize(1);
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(created.getId())).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"MOVE, true", "DELETE, false"})
    void progressDeletionHandlesResources(String disposition, boolean keep) throws Exception {
        Task task = createTask("Task with progress to delete", TaskStatus.IN_PROGRESS);
        ProgressUpdate update = new ProgressUpdate();
        update.setTask(task);
        update.setDescription("Initial draft");
        update = updates.save(update);

        MockMultipartFile file = new MockMultipartFile("file", "progress.txt", "text/plain", "draft".getBytes());
        mvc.perform(multipart("/tasks/{taskId}/progress/{progressId}/attachments", task.getId(), update.getId()).file(file))
                .andExpect(status().is3xxRedirection());

        var attachment = attachments.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId()).get(0);
        var link = attachmentService.addProgressLink(task.getId(), update.getId(), "Draft", "https://example.org/draft");
        mvc.perform(post("/tasks/{taskId}/progress/{progressId}/delete", task.getId(), update.getId())
                        .param("resourceDisposition", disposition))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        assertThat(updates.findById(update.getId())).isEmpty();
        assertThat(attachments.existsById(attachment.getId())).isEqualTo(keep);
        assertThat(links.existsById(link.getId())).isEqualTo(keep);
        assertThat(Files.exists(Path.of("target/test-storage/progress-attachments", attachment.getStoredName()))).isEqualTo(keep);
        if (keep) {
            assertThat(attachmentService.filesForTask(task.getId())).extracting(Attachment::getId).containsExactly(attachment.getId());
            assertThat(attachmentService.linksForTask(task.getId())).extracting("id").containsExactly(link.getId());
        }
    }

    @Test
    void rollingBackAttachmentReplacementKeepsTheOriginalAndRemovesTheNewFile() throws Exception {
        Task task = createTask("Attachment rollback", TaskStatus.IN_PROGRESS);
        Path storage = Path.of("target/test-storage/task-attachments");
        Attachment original = attachmentService.store(task.getId(),
                new MockMultipartFile("file", "original.txt", "text/plain", new byte[]{1}));
        Path replacementPath = transactionTemplate.execute(transaction -> {
            try {
                Attachment replacement = attachmentService.store(task.getId(),
                        new MockMultipartFile("file", "replacement.txt", "text/plain", new byte[]{2}));
                attachmentService.deleteFile(task.getId(), original.getId());
                assertThat(storage.resolve(original.getStoredName())).exists();
                transaction.setRollbackOnly();
                return storage.resolve(replacement.getStoredName());
            } catch (java.io.IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        });

        assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(task.getId()))
                .extracting(Attachment::getId).containsExactly(original.getId());
        assertThat(storage.resolve(original.getStoredName())).exists();
        assertThat(replacementPath).doesNotExist();

        attachmentService.deleteFile(task.getId(), original.getId());
        assertThat(storage.resolve(original.getStoredName())).doesNotExist();
    }

    @Test
    void taskDeletionCleansUpAttachmentsAndRecords() throws Exception {
        Task task = createTask("Task to delete completely", TaskStatus.IN_PROGRESS);
        MockMultipartFile file = new MockMultipartFile("file", "delete-me.txt", "text/plain", "delete content".getBytes());
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(file)).andExpect(status().is3xxRedirection());

        assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(task.getId())).hasSize(1);

        mvc.perform(post("/tasks/{id}/delete", task.getId()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks"))
                .andExpect(flash().attribute("deletedTaskId", task.getId()))
                .andExpect(flash().attribute("deletedTaskName", "Task to delete completely"));

        assertThat(tasks.findById(task.getId())).isEmpty();
        assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(task.getId())).isEmpty();

        // PostgreSQL records this through its delete trigger. Supply the equivalent H2 fixture.
        activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(), category.getName(),
                category.getColor(), TaskActivity.Action.DELETED, task.getStatus(), null,
                java.time.LocalDateTime.now(), null));
        mvc.perform(get("/history").param("action", "DELETED").param("category", "")
                        .param("from", "").param("to", "").param("view", "list"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("deleted", true))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history-task-events")));
    }

    @Test
    void deletingRunningTaskStopsAndRestoresTimerSession() throws Exception {
        Task task = createTask("Running task deleted with undo", TaskStatus.IN_PROGRESS);

        mvc.perform(post("/tasks/{id}/timer/start", task.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        mvc.perform(post("/tasks/{id}/delete", task.getId())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(tasks.findById(task.getId())).isEmpty();

        mvc.perform(post("/tasks/{id}/undo-delete", task.getId())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        Task restored = tasks.findAll().stream()
                .filter(item -> item.getName().equals("Running task deleted with undo"))
                .findFirst()
                .orElseThrow();
        assertThat(restored.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(restored.getTimerStartedAt()).isNull();
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(restored.getId())).hasSize(1);
    }

    @Test
    void restoringALegacyRunningTimerStopsItAtTheDeletionTime() throws Exception {
        Task task = createTask("Previously deleted while timing", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/delete", task.getId())).andExpect(status().is3xxRedirection());

        var deletedAt = java.time.LocalDateTime.now().minusHours(1).withNano(0);
        var startedAt = deletedAt.minusMinutes(2);
        String snapshot = jdbc.queryForObject("select snapshot from deleted_tasks where task_id = ?",
                String.class, task.getId());
        var snapshotTree = objectMapper.readTree(snapshot);
        var deleted = (com.fasterxml.jackson.databind.node.ObjectNode) snapshotTree.get("task");
        deleted.put("timerStatus", "RUNNING");
        deleted.set("timerStartedAt", objectMapper.valueToTree(startedAt));
        deleted.set("timerSessionStartedAt", objectMapper.valueToTree(startedAt));
        jdbc.update("update deleted_tasks set snapshot = ?, deleted_at = ? where task_id = ?",
                objectMapper.writeValueAsString(snapshotTree), deletedAt, task.getId());

        mvc.perform(post("/tasks/{id}/undo-delete", task.getId()).header("Accept", "application/json"))
                .andExpect(status().isOk());
        Task restored = tasks.findAll().stream().filter(item -> item.getName().equals(task.getName()))
                .findFirst().orElseThrow();
        assertThat(restored.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(restored.getTotalTimeSpentSeconds()).isEqualTo(120);
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(restored.getId()))
                .singleElement().satisfies(session -> assertThat(session.getEndedAt()).isEqualTo(deletedAt));
    }

    @Test
    void taskDeletionSupportsUndoAndRestoresTaskHistoryAndFiles() throws Exception {
        Task task = createTask("Important Task To Undo", TaskStatus.IN_PROGRESS);
        task.setDescription("Must not be lost accidentally");
        addTimerAndIterationHistory(task);
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(new MockMultipartFile("files", "progress.txt", "text/plain", "retained progress".getBytes()))
                        .param("description", "Progress to restore")
                        .param("linkUrls", "https://example.com/progress"))
                .andExpect(status().is3xxRedirection());

        // Add a reference link to the task
        com.productivity.attachment.entity.ReferenceLink link = new ReferenceLink();
        link.setTaskId(task.getId());
        link.setUrl("https://github.com/example/issue/99");
        link.setLabel("Issue #99");
        links.save(link);

        Long taskId = task.getId();

        // 1. Delete task via standard form submission
        mvc.perform(post("/tasks/{id}/delete", taskId))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks"))
                .andExpect(flash().attribute("deletedTaskId", taskId))
                .andExpect(flash().attribute("deletedTaskName", "Important Task To Undo"));

        assertThat(tasks.findById(taskId)).isEmpty();

        mvc.perform(get("/trash").param("query", " important TASK "))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Important Task To Undo")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/trash/" + taskId + "/restore")));

        mvc.perform(get("/trash").param("category", category.getName()).param("status", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("matchCount", 1));
        mvc.perform(get("/trash").param("status", "COMPLETED"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("matchCount", 0))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("No matching tasks"),
                        org.hamcrest.Matchers.containsString("Clear search and filters"),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/images/trash-empty.svg")))));
        String trashPanel = mvc.perform(get("/trash/{id}", taskId).param("panel", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("Task deleted"),
                        org.hamcrest.Matchers.containsString("Work session"),
                        org.hamcrest.Matchers.containsString("Progress to restore"),
                        org.hamcrest.Matchers.containsString("progress.txt"),
                        org.hamcrest.Matchers.containsString("https://example.com/progress"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Edit update"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(trashPanel).contains("Progress timeline", "task-detail-timeline", "history-panel-title",
                        "history-task-summary", "href=\"#trash-related\"", "timeline-work-sessions",
                        "Previous iterations history", "First iteration", "data-trash-title")
                .doesNotContain("href=\"#trash-files\"", "href=\"#trash-links\"",
                        "data-history-add-progress", "js-edit-session", "js-edit-iteration-note");
        assertThat(trashPanel.split("data-timeline-action="))
                .anySatisfy(card -> assertThat(card).startsWith("\"CREATED\"").contains("Issue #99"))
                .anySatisfy(card -> assertThat(card).contains("Progress to restore", "progress.txt",
                        "https://example.com/progress").doesNotContain("Issue #99"));
        mvc.perform(get("/trash/{id}", taskId))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("/css/task-detail.css"),
                        org.hamcrest.Matchers.containsString("/css/task-panel.css"),
                        org.hamcrest.Matchers.containsString("Progress timeline"))));

        // 2. Restore from Trash
        MvcResult result = mvc.perform(post("/trash/{id}/restore", taskId))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("success", "Task restored: Important Task To Undo"))
                .andReturn();

        String redirectTarget = result.getResponse().getRedirectedUrl();
        Long restoredId = Long.valueOf(redirectTarget.substring(redirectTarget.lastIndexOf('/') + 1));

        assertThat(restoredId).isEqualTo(taskId);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId))
                .anyMatch(event -> event.getAction() == TaskActivity.Action.RESTORED);
        // 3. Verify task is restored with properties intact
        Task restored = tasks.findById(restoredId).orElseThrow();
        assertThat(restored.getName()).isEqualTo("Important Task To Undo");
        assertThat(restored.getDescription()).isEqualTo("Must not be lost accidentally");
        assertThat(restored.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);

        assertThat(restored.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(restored.getTimerStartedAt()).isNull();
        assertThat(restored.getTimerAccumulatedSeconds()).isZero();
        assertThat(restored.getTotalTimeSpentSeconds()).isEqualTo(3660);
        assertThat(restored.isStarred()).isTrue();
        assertThat(iterations.findByTaskIdOrderByIterationNumberAsc(restored.getId())).singleElement()
                .satisfies(item -> assertThat(item.getCompletionNote()).isEqualTo("First iteration"));
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(restored.getId())).hasSize(2);
        var restoredLinks = links.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(restoredId);
        assertThat(restoredLinks).singleElement().satisfies(item -> {
            assertThat(item.getUrl()).isEqualTo("https://github.com/example/issue/99");
            assertThat(item.getLabel()).isEqualTo("Issue #99");
        });
        var restoredProgress = updates.findByTaskIdOrderByRecordedAtDesc(restoredId).get(0);
        assertThat(restoredProgress.getDescription()).isEqualTo("Progress to restore");
        assertThat(links.findByProgressUpdateIdOrderByCreatedAtDesc(restoredProgress.getId()))
                .singleElement().satisfies(item -> assertThat(item.getUrl()).isEqualTo("https://example.com/progress"));
        var restoredFile = attachments.findByProgressUpdateIdOrderByCreatedAtDesc(restoredProgress.getId()).get(0);
        mvc.perform(get("/tasks/{taskId}/attachments/{attachmentId}", restoredId, restoredFile.getId()))
                .andExpect(status().isOk()).andExpect(content().bytes("retained progress".getBytes()));
        mvc.perform(post("/tasks/{id}/undo-delete", taskId).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/tasks/{id}/delete", taskId)).andExpect(status().is3xxRedirection());
        mvc.perform(get("/trash/{id}", taskId).param("panel", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Task restored")));
    }

    @Test
    void trashRestoreOffersUndoForOnlyTheTasksRestoredByThatAction() throws Exception {
        Task first = createTask("Restore with attachment", TaskStatus.IN_PROGRESS);
        Task second = createTask("Restore from selection", TaskStatus.YET_TO_START);
        Task live = createTask("Already active", TaskStatus.YET_TO_START);
        var file = attachmentService.store(first.getId(),
                new MockMultipartFile("files", "undo-restore.txt", "text/plain", "keep this file".getBytes()));
        mvc.perform(post("/tasks/{id}/delete", first.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/delete", second.getId())).andExpect(status().is3xxRedirection());

        MvcResult restored = mvc.perform(post("/trash/restore")
                        .param("ids", first.getId().toString(), second.getId().toString(), live.getId().toString())
                        .param("query", "Restore"))
                .andExpect(redirectedUrl("/trash?query=Restore"))
                .andExpect(flash().attributeExists("restoreUndoIds"))
                .andReturn();
        var undoIds = (List<?>) restored.getFlashMap().get("restoreUndoIds");
        assertThat(undoIds).hasSize(2);
        mvc.perform(get("/trash").flashAttrs(restored.getFlashMap()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("action=\"/trash/undo-restore\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(">Undo</button>")));

        String[] activityIds = undoIds.stream().map(Object::toString).toArray(String[]::new);
        mvc.perform(post("/trash/undo-restore").param("activityIds", activityIds).param("query", "Restore"))
                .andExpect(redirectedUrl("/trash?query=Restore"))
                .andExpect(flash().attribute("success", "2 tasks returned to Trash."));
        assertThat(tasks.findById(first.getId())).isEmpty();
        assertThat(tasks.findById(second.getId())).isEmpty();
        assertThat(tasks.findById(live.getId())).isPresent();
        var retainedFile = attachments.findByTaskIdOrderByCreatedAtDesc(first.getId());
        assertThat(retainedFile).isEmpty();
        String preview = mvc.perform(get("/trash/{id}", first.getId()).param("panel", "true"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).contains(file.getOriginalName(), "Task restored");

        mvc.perform(post("/trash/{id}/restore", first.getId()).param("workspace", "true"))
                .andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attributeExists("restoreUndoIds"));
        mvc.perform(post("/trash/undo-restore").param("activityIds", activityIds))
                .andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attribute("error", "This restore can no longer be undone."));
        assertThat(tasks.findById(first.getId())).isPresent();
        assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(first.getId())).singleElement()
                .satisfies(attachment -> assertThat(attachment.getOriginalName()).isEqualTo(file.getOriginalName()));
    }

    @Test
    void trashRestoresArchiveLineageAndStableIterationIdentity() throws Exception {
        Task source = createTask("Active source for archive", TaskStatus.YET_TO_START);
        Task archived = createTask("Archived branch to restore", TaskStatus.IN_PROGRESS);
        archived.setArchived(true);
        archived.setArchivedAt(LocalDateTime.now().minusHours(1));
        archived.setArchivedFromTaskId(source.getId());
        tasks.save(archived);
        TaskIteration iteration = new TaskIteration();
        iteration.setTask(archived);
        iteration.setStartedAt(LocalDateTime.now().minusDays(2));
        Long iterationId = iterations.save(iteration).getId();
        TaskTimeLog session = new TaskTimeLog(archived, iteration.getStartedAt(),
                iteration.getStartedAt().plusMinutes(1), 60, "Archived work");
        session.setIterationNumber(1);
        timeLogs.save(session);

        mvc.perform(post("/tasks/{id}/delete", archived.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/undo-delete", archived.getId())).andExpect(status().is3xxRedirection());
        assertThat(taskService.iterationArchives(source.getId())).singleElement().satisfies(restored -> {
            assertThat(restored.getId()).isEqualTo(archived.getId());
            assertThat(restored.getArchivedAt()).isNotNull();
        });
        assertThat(iterations.findByTaskIdAndIterationNumber(archived.getId(), 1)).get()
                .extracting(TaskIteration::getId).isEqualTo(iterationId);
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(archived.getId())).singleElement()
                .extracting(TaskTimeLog::getIterationNumber).isEqualTo(1);
    }

    private void addTimerAndIterationHistory(Task task) {
        LocalDate day = LocalDate.of(2026, 6, 30);
        var started = day.atTime(23, 30);
        task.setBoardPosition(4);
        task.setBoardPositionDate(day);
        task.setIteration(2);
        task.setTotalTimeSpentSeconds(3600);
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerAccumulatedSeconds(60);
        task.setTimerSessionStartedAt(day.atTime(18, 0));
        task.setTimerSessionNote("Paused session note");
        task.setStarred(true);
        task.setStarredAt(day.atTime(17, 30));
        task.setTimerDailySeconds(Map.of(day, 60L));
        task.setTimerIntervals(List.of(new TimerInterval(day.atTime(18, 0), day.atTime(18, 1))));
        tasks.save(task);

        TaskIteration iteration = new TaskIteration();
        iteration.setTask(task);
        iteration.setStartedAt(started);
        iteration.setCompletedAt(started.plusHours(1));
        iteration.setCompletionNote("First iteration");
        iterations.save(iteration);

        TaskTimeLog log = new TaskTimeLog(task, started, started.plusHours(1), 3600, "Split session");
        log.setDailySeconds(Map.of(day, 2400L, day.plusDays(1), 1200L));
        log.setIterationNumber(1);
        timeLogs.save(log);
    }

    private void assertTimerAndIterationHistory(Task task) {
        LocalDate day = LocalDate.of(2026, 6, 30);
        assertThat(task.getBoardPosition()).isEqualTo(4);
        assertThat(task.getBoardPositionDate()).isEqualTo(day);
        assertThat(task.getIteration()).isEqualTo(2);
        assertThat(task.getTotalTimeSpentSeconds()).isEqualTo(3600);
        assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.PAUSED);
        assertThat(task.getTimerAccumulatedSeconds()).isEqualTo(60);
        assertThat(task.getTimerSessionStartedAt()).isEqualTo(day.atTime(18, 0));
        assertThat(task.getTimerSessionNote()).isEqualTo("Paused session note");
        assertThat(task.isStarred()).isTrue();
        assertThat(task.getStarredAt()).isEqualTo(day.atTime(17, 30));
        assertThat(task.getTimerDailySeconds()).containsExactlyEntriesOf(Map.of(day, 60L));
        assertThat(task.getTimerIntervals()).containsExactly(new TimerInterval(day.atTime(18, 0), day.atTime(18, 1)));
        assertThat(iterations.findByTaskIdOrderByIterationNumberAsc(task.getId())).singleElement()
                .satisfies(item -> assertThat(item.getCompletionNote()).isEqualTo("First iteration"));
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())).singleElement().satisfies(item -> {
            assertThat(item.getNote()).isEqualTo("Split session");
            assertThat(item.getIterationNumber()).isEqualTo(1);
            assertThat(item.secondsOn(day)).isEqualTo(2400);
            assertThat(item.secondsOn(day.plusDays(1))).isEqualTo(1200);
        });
    }

    @Test
    void trashPurgesOneTaskThenEmptiesWithoutTouchingLiveTasks() throws Exception {
        var initialTrash = mvc.perform(get("/trash")).andExpect(status().isOk()).andReturn();
        int deletedBefore = (int) initialTrash.getModelAndView().getModel().get("deletedLast30Days");
        int restoredBefore = (int) initialTrash.getModelAndView().getModel().get("restoredLast30Days");
        int purgedBefore = (int) initialTrash.getModelAndView().getModel().get("permanentlyDeletedCount");

        Task first = createTask("Delete permanently", TaskStatus.IN_PROGRESS);
        Task second = createTask("Empty Trash example", TaskStatus.YET_TO_START);
        Task active = createTask("Keep active", TaskStatus.IN_PROGRESS);
        var file = new MockMultipartFile("file", "keep-until-purge.txt", "text/plain", new byte[]{1});
        Path storage = Path.of("target/test-storage/task-attachments");
        var retainedFile = attachmentService.store(first.getId(), file);
        Path firstFile = storage.resolve(retainedFile.getStoredName());
        Path activeFile = storage.resolve(attachmentService.store(active.getId(), file).getStoredName());

        mvc.perform(post("/tasks/{id}/delete", first.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/delete", second.getId())).andExpect(status().is3xxRedirection());
        assertThat(firstFile).exists();
        mvc.perform(get("/trash/{id}/files/{fileId}", first.getId(), retainedFile.getId()))
                .andExpect(status().isOk())
                .andExpect(content().bytes(file.getBytes()));
        mvc.perform(get("/trash/{id}/files/{fileId}", second.getId(), retainedFile.getId()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/trash/{id}", first.getId())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("keep-until-purge.txt"),
                        org.hamcrest.Matchers.containsString("id=\"trashDeleteModal\""),
                        org.hamcrest.Matchers.containsString("id=\"trashDeleteForm\""))));
        activity.save(new TaskActivity(first.getId(), first.getName(), category.getId(), category.getName(),
                category.getColor(), TaskActivity.Action.DELETED, first.getStatus(), null,
                java.time.LocalDateTime.now(), null));

        mvc.perform(post("/trash/purge").param("confirmed", "true"))
                .andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attribute("error", "Review and confirm the tasks before permanently deleting them."));
        var review = mvc.perform(post("/trash/review").param("ids", first.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("data-trash-review-entries"),
                        org.hamcrest.Matchers.containsString("data-trash-review-entry"),
                        org.hamcrest.Matchers.containsString("data-status=\"IN_PROGRESS\""),
                        org.hamcrest.Matchers.containsString("data-status-label=\"In progress\""))))
                .andReturn();
        var reviewSession = (org.springframework.mock.web.MockHttpSession) review.getRequest().getSession(false);
        var token = (String) review.getModelAndView().getModel().get("token");
        mvc.perform(post("/trash/purge").session(reviewSession).param("token", token).param("confirmed", "true"))
                .andExpect(redirectedUrl("/trash")).andExpect(flash().attribute("success", "1 task permanently deleted."));
        assertThat(firstFile).doesNotExist();
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(first.getId())).isEmpty();
        mvc.perform(get("/trash/{id}", first.getId()).param("panel", "true"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/trash/{id}/restore", first.getId())).andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attribute("error", "This task is no longer in Trash."));
        mvc.perform(get("/trash")).andExpect(status().isOk())
                .andExpect(model().attribute("trashCount", 1))
                .andExpect(model().attribute("deletedLast30Days", deletedBefore + 2))
                .andExpect(model().attribute("restoredLast30Days", restoredBefore))
                .andExpect(model().attribute("permanentlyDeletedCount", purgedBefore + 1))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("/images/trash-banner.svg"),
                        org.hamcrest.Matchers.containsString("/images/trash-banner-wave.svg"),
                        org.hamcrest.Matchers.containsString("/images/trash-banner-wave-dark.svg"),
                        org.hamcrest.Matchers.containsString("Deleted tasks (last 30 days)"),
                        org.hamcrest.Matchers.containsString("Restored (last 30 days)"),
                        org.hamcrest.Matchers.containsString("Permanently deleted"),
                        org.hamcrest.Matchers.containsString("id=\"trashDeleteModal\""),
                        org.hamcrest.Matchers.containsString("id=\"trashDeleteItemTemplate\""))));

        var emptyReview = mvc.perform(post("/trash/review").param("all", "true"))
                .andExpect(status().isOk()).andReturn();
        var emptySession = (org.springframework.mock.web.MockHttpSession) emptyReview.getRequest().getSession(false);
        var emptyToken = (String) emptyReview.getModelAndView().getModel().get("token");

        Task newEntry = createTask("Deleted after review", TaskStatus.YET_TO_START);
        mvc.perform(post("/tasks/{id}/delete", newEntry.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/trash/purge").session(emptySession).param("token", emptyToken).param("confirmed", "true"))
                .andExpect(redirectedUrl("/trash")).andExpect(flash().attribute("success", "1 task permanently deleted."));
        mvc.perform(post("/trash/restore").param("ids", newEntry.getId().toString(), second.getId().toString()))
                .andExpect(redirectedUrl("/trash")).andExpect(flash().attribute("success", "1 task restored. 1 already removed from Trash."));
        mvc.perform(get("/trash")).andExpect(status().isOk())
                .andExpect(model().attribute("trashCount", 0))
                .andExpect(model().attribute("deletedLast30Days", deletedBefore + 3))
                .andExpect(model().attribute("restoredLast30Days", restoredBefore + 1))
                .andExpect(model().attribute("permanentlyDeletedCount", purgedBefore + 2))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("Trash is empty"),
                        org.hamcrest.Matchers.containsString("When you delete a task, it will appear here for 30 days"),
                        org.hamcrest.Matchers.containsString("/images/trash-empty.svg"),
                        org.hamcrest.Matchers.containsString("/images/trash-empty-wave.svg"),
                        org.hamcrest.Matchers.containsString("Back to Tasks"))));
        mvc.perform(get("/trash/activity")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("1 permanently deleted")));
        assertThat(tasks.findById(active.getId())).isPresent();
        assertThat(activeFile).exists();
        attachmentService.deleteFile(active.getId(), attachments.findByTaskIdOrderByCreatedAtDesc(active.getId()).get(0).getId());
    }

    @Test
    void viewingTaskRemovesManuallyDeletedAttachmentRecords() throws Exception {
        Task task = createTask("Task with a deleted attachment", TaskStatus.IN_PROGRESS);
        var missing = attachmentService.store(task.getId(),
                new MockMultipartFile("file", "manually-deleted.txt", "text/plain", new byte[]{1}));
        var available = attachmentService.store(task.getId(),
                new MockMultipartFile("file", "still-available.txt", "text/plain", new byte[]{1}));
        var update = new ProgressUpdate();
        update.setTask(task);
        update.setDescription("Progress with a deleted attachment");
        update = updates.save(update);
        var missingProgress = attachmentService.storeProgressAttachment(task.getId(), update.getId(),
                new MockMultipartFile("file", "deleted-progress.txt", "text/plain", new byte[]{1}));
        java.nio.file.Files.delete(Path.of("target/test-storage/task-attachments").resolve(missing.getStoredName()));
        java.nio.file.Files.delete(Path.of("target/test-storage/progress-attachments").resolve(missingProgress.getStoredName()));

        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("still-available.txt")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("manually-deleted.txt"))));

        assertThat(attachments.findById(missing.getId())).isEmpty();
        assertThat(attachments.findById(missingProgress.getId())).isEmpty();
        assertThat(attachments.findById(available.getId())).isPresent();
        mvc.perform(get("/tasks/{taskId}/attachments/{attachmentId}", task.getId(), missing.getId()))
                .andExpect(status().isNotFound());
    }

    @Test
    void bulkTrashRestoreRollsBackIfAnAttachmentIsMissing() throws Exception {
        Task first = createTask("Bulk restore ready", TaskStatus.YET_TO_START);
        Task second = createTask("Bulk restore missing file", TaskStatus.IN_PROGRESS);
        var file = new MockMultipartFile("file", "missing.txt", "text/plain", new byte[]{1});
        var attachment = attachmentService.store(second.getId(), file);
        Path missing = Path.of("target/test-storage/task-attachments").resolve(attachment.getStoredName());
        mvc.perform(post("/tasks/{id}/delete", first.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/delete", second.getId())).andExpect(status().is3xxRedirection());
        java.nio.file.Files.delete(missing);

        mvc.perform(post("/trash/restore").param("ids", first.getId().toString(), second.getId().toString()))
                .andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attribute("error", "The selected tasks could not be restored. Check that their attachments are available."));
        mvc.perform(get("/trash")).andExpect(status().isOk()).andExpect(model().attribute("trashCount", 2));
        assertThat(tasks.findAll()).extracting(Task::getName)
                .doesNotContain(first.getName(), second.getName());
    }

    @Test
    void trashRetriesAttachmentCleanupAfterAnObstructedPurge() throws Exception {
        Task task = createTask("Retry Trash cleanup", TaskStatus.IN_PROGRESS);
        var file = new MockMultipartFile("file", "retry.txt", "text/plain", new byte[]{1});
        String storedName = attachmentService.store(task.getId(), file).getStoredName();
        Path path = Path.of("target/test-storage/task-attachments").resolve(storedName);
        mvc.perform(post("/tasks/{id}/delete", task.getId())).andExpect(status().is3xxRedirection());
        java.nio.file.Files.delete(path);
        java.nio.file.Files.createDirectory(path);
        try {
            var review = mvc.perform(post("/trash/review").param("ids", task.getId().toString()))
                    .andExpect(status().isOk()).andReturn();
            var session = (org.springframework.mock.web.MockHttpSession) review.getRequest().getSession(false);
            var token = (String) review.getModelAndView().getModel().get("token");
            mvc.perform(post("/trash/purge").session(session).param("token", token).param("confirmed", "true"))
                    .andExpect(redirectedUrl("/trash"))
                    .andExpect(flash().attribute("error", "Some attachment files are queued for cleanup. Retry in Trash activity."));
            mvc.perform(get("/trash/activity")).andExpect(status().isOk())
                    .andExpect(model().attribute("pendingFiles", 1));
        } finally {
            java.nio.file.Files.deleteIfExists(path);
        }
        java.nio.file.Files.writeString(path, "Attachment left after the obstruction clears");
        mvc.perform(post("/trash/retry-cleanup")).andExpect(redirectedUrl("/trash/activity"))
                .andExpect(flash().attribute("success", "Trash attachment cleanup is complete."));
        assertThat(path).doesNotExist();
        mvc.perform(get("/trash/activity")).andExpect(model().attribute("pendingFiles", 0));
    }

    @Test
    void trashResetsPermanentlyDeletedMetricWithoutRemovingActivityHistory() throws Exception {
        Task first = createTask("Purge before reset", TaskStatus.YET_TO_START);
        Task second = createTask("Purge after reset", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/delete", first.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/delete", second.getId())).andExpect(status().is3xxRedirection());

        var firstReview = mvc.perform(post("/trash/review").param("ids", first.getId().toString()))
                .andExpect(status().isOk()).andReturn();
        var firstSession = (org.springframework.mock.web.MockHttpSession) firstReview.getRequest().getSession(false);
        var firstToken = (String) firstReview.getModelAndView().getModel().get("token");
        mvc.perform(post("/trash/purge").session(firstSession).param("token", firstToken).param("confirmed", "true"))
                .andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attribute("success", "1 task permanently deleted."));

        var beforeReset = mvc.perform(get("/trash")).andExpect(status().isOk()).andReturn();
        int purgedBeforeReset = (int) beforeReset.getModelAndView().getModel().get("permanentlyDeletedCount");
        assertThat(purgedBeforeReset).isGreaterThanOrEqualTo(1);
        String htmlBeforeReset = beforeReset.getResponse().getContentAsString();
        assertThat(htmlBeforeReset).contains("data-trash-reset-purged");
        assertThat(htmlBeforeReset).contains("/trash/reset-permanently-deleted");

        mvc.perform(post("/trash/reset-permanently-deleted").param("query", "after"))
                .andExpect(redirectedUrl("/trash?query=after"))
                .andExpect(flash().attribute("success", "Permanently deleted count reset."));

        mvc.perform(get("/trash"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("permanentlyDeletedCount", 0))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("disabled=\"disabled\"")));

        mvc.perform(get("/trash/activity"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("1 permanently deleted")));

        mvc.perform(post("/trash/reset-permanently-deleted"))
                .andExpect(redirectedUrl("/trash"))
                .andExpect(flash().attribute("success", "Permanently deleted count is already 0."));

        var secondReview = mvc.perform(post("/trash/review").param("ids", second.getId().toString()))
                .andExpect(status().isOk()).andReturn();
        var secondSession = (org.springframework.mock.web.MockHttpSession) secondReview.getRequest().getSession(false);
        var secondToken = (String) secondReview.getModelAndView().getModel().get("token");
        mvc.perform(post("/trash/purge").session(secondSession).param("token", secondToken).param("confirmed", "true"))
                .andExpect(redirectedUrl("/trash"));

        mvc.perform(get("/trash"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("permanentlyDeletedCount", 1));
    }

    @Test
    void trashDeletedMetricShowsOnlyLast30Days() throws Exception {
        var initial = mvc.perform(get("/trash")).andExpect(status().isOk()).andReturn();
        int deletedBefore = (int) initial.getModelAndView().getModel().get("deletedLast30Days");
        int restoredBefore = (int) initial.getModelAndView().getModel().get("restoredLast30Days");

        jdbc.update("insert into trash_operations (action, task_count, occurred_at) values (?, ?, ?)",
                "TRASHED", 4, java.time.LocalDateTime.now().minusDays(31));
        jdbc.update("insert into trash_operations (action, task_count, occurred_at) values (?, ?, ?)",
                "RESTORED", 2, java.time.LocalDateTime.now().minusDays(31));

        Task recent = createTask("Recent deleted task", TaskStatus.YET_TO_START);
        mvc.perform(post("/tasks/{id}/delete", recent.getId())).andExpect(status().is3xxRedirection());

        mvc.perform(get("/trash"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("trashCount", 1))
                .andExpect(model().attribute("deletedLast30Days", deletedBefore + 1))
                .andExpect(model().attribute("restoredLast30Days", restoredBefore));
    }

    @Test
    void taskDeletionViaAjaxReturnsUndoJsonAndCanBeUndone() throws Exception {
        Task task = createTask("Ajax Deletion Task", TaskStatus.YET_TO_START);
        Long taskId = task.getId();

        // 1. Delete via AJAX
        mvc.perform(post("/tasks/{id}/delete", taskId)
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.taskId").value(taskId))
                .andExpect(jsonPath("$.taskName").value("Ajax Deletion Task"))
                .andExpect(jsonPath("$.undoUrl").value("/tasks/" + taskId + "/undo-delete"));

        assertThat(tasks.findById(taskId)).isEmpty();

        // 2. Undo via AJAX
        MvcResult undoResult = mvc.perform(post("/tasks/{id}/undo-delete", taskId)
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.restored").value(true))
                .andExpect(jsonPath("$.taskId").exists())
                .andReturn();

        Number restoredTaskId = com.jayway.jsonpath.JsonPath.read(undoResult.getResponse().getContentAsString(), "$.taskId");
        assertThat(tasks.findById(restoredTaskId.longValue())).isPresent();
        assertThat(tasks.findById(restoredTaskId.longValue()).orElseThrow().getName()).isEqualTo("Ajax Deletion Task");
    }

    @Test
    void boardQuickStatusActionWithRedirect() throws Exception {
        Task task = createTask("Board task", TaskStatus.YET_TO_START);

        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .param("status", "IN_PROGRESS")
                        .param("redirectUrl", "/board?date=" + LocalDate.now()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/board?date=" + LocalDate.now()));

        Task updated = tasks.findById(task.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void completeTaskWithDetailsFilesAndLinks() throws Exception {
        Task task = createTask("Complete milestone task", TaskStatus.IN_PROGRESS);
        MockMultipartFile file = new MockMultipartFile("files", "milestone-report.pdf", "application/pdf", "Final milestone report".getBytes());

        mvc.perform(multipart("/tasks/{id}/status", task.getId())
                        .file(file)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Milestone delivered with all test scenarios verified.")
                        .param("linkUrl", "https://github.com/example/repo/pull/123")
                        .param("linkLabel", "Pull Request #123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        Task completed = tasks.findById(task.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.getCompletionNote()).isEqualTo("Milestone delivered with all test scenarios verified.");
        assertThat(completed.getCompletedAt()).isNotNull();

        // Verify attachment saved
        var taskFiles = attachments.findByTaskIdOrderByCreatedAtDesc(task.getId());
        assertThat(taskFiles).hasSize(1);
        assertThat(taskFiles.get(0).getOriginalName()).isEqualTo("milestone-report.pdf");

        // Verify reference link saved
        var taskLinks = links.findByTaskIdOrderByCreatedAtDesc(task.getId());
        assertThat(taskLinks).hasSize(1);
        assertThat(taskLinks.get(0).getUrl()).isEqualTo("https://github.com/example/repo/pull/123");
        assertThat(taskLinks.get(0).getLabel()).isEqualTo("Pull Request #123");
    }

    @Test
    void completeTaskViaAjaxReturnsJson() throws Exception {
        Task task = createTask("Ajax complete task", TaskStatus.IN_PROGRESS);

        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .header("X-Requested-With", "XMLHttpRequest")
                        .param("status", "COMPLETED")
                        .param("completionNote", "Completed via modal dialog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.statusLabel").value("Completed"));

        Task completed = tasks.findById(task.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.getCompletionNote()).isEqualTo("Completed via modal dialog");
    }

    @Test
    void reworkSameTaskSeparatesIterationNotesAndKeepsFiles() throws Exception {
        // 1. Create task with description and initial file attachment
        MockMultipartFile file = new MockMultipartFile("attachment", "design_spec.txt", "text/plain", "Specification v1".getBytes());
        mvc.perform(multipart("/tasks/save")
                        .file(file)
                        .param("name", "Redesign Homepage")
                        .param("description", "Unified homepage with enterprise visual style.")
                        .param("plannedDate", LocalDate.now().toString())
                        .param("deadline", LocalDate.now().plusDays(3).toString())
                        .param("status", "IN_PROGRESS")
                        .param("priority", "HIGH")
                        .param("categoryId", category.getId().toString())
                        .param("linkLabel", "Figma Design")
                        .param("linkUrl", "https://figma.com/design/123"))
                .andExpect(status().is3xxRedirection());

        Task task = tasks.findAll().get(0);
        Long taskId = task.getId();
        assertThat(task.getIteration()).isEqualTo(1);
        assertThat(task.getDescription()).isEqualTo("Unified homepage with enterprise visual style.");
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId)).hasSize(1);
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(taskId)).hasSize(1);

        // 2. Add progress update for Iteration 1
        mvc.perform(post("/tasks/{id}/progress", taskId)
                        .param("description", "Completed initial draft mockup"))
                .andExpect(status().is3xxRedirection());
        assertThat(updates.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, 1)).hasSize(1);

        // 3. Mark completed for Iteration 1
        mvc.perform(post("/tasks/{id}/status", taskId)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Mockup sent for client approval"))
                .andExpect(status().is3xxRedirection());

        Task completed = tasks.findById(taskId).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.getIteration()).isEqualTo(1);

        // 4. Trigger Rework on the SAME task
        mvc.perform(post("/tasks/{id}/rework", taskId)
                        .param("plannedDate", LocalDate.now().plusDays(1).toString())
                        .param("notes", "Refine the layout for iteration two")
                        .param("deadline", LocalDate.now().plusDays(5).toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + taskId));

        // 5. Verify task is reworked: same ID, new notes, same files, with iteration 2 in Yet to Start
        Task reworked = tasks.findById(taskId).orElseThrow();
        assertThat(reworked.getId()).isEqualTo(taskId);
        assertThat(reworked.getIteration()).isEqualTo(2);
        assertThat(reworked.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
        assertThat(reworked.getCompletedAt()).isNull();
        assertThat(reworked.getCompletionNote()).isNull();
        assertThat(reworked.getDescription()).isEqualTo("Refine the layout for iteration two");
        assertThat(iterations.findByTaskIdAndIterationNumber(taskId, 1)).hasValueSatisfying(first ->
                assertThat(first.getTaskNotes()).isEqualTo("Unified homepage with enterprise visual style."));
        var iter2Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId)).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(iter2Doc.selectFirst("#taskNotesView").text()).isEqualTo("Refine the layout for iteration two");
        var schedule = iter2Doc.selectFirst("section[data-iteration-details=2] [data-iteration-schedule]");
        assertThat(schedule.select("dt").eachText()).containsExactly("Planned date", "Due date");
        assertThat(schedule.select("time").eachAttr("datetime"))
                .containsExactly(reworked.getPlannedDate().toString(), reworked.getDeadline().toString());
        assertThat(iter2Doc.select("#task-progress-timeline").text())
                .doesNotContain("Unified homepage with enterprise visual style.", "Mockup sent for client approval");
        assertThat(iter2Doc.select("section[aria-labelledby=taskResourceFilesTitle] .task-resource-count").text()).isEqualTo("0");
        assertThat(iter2Doc.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("1");
        assertThat(iter2Doc.selectFirst("#otherIterationsSection [data-other-iteration=1] a.other-iteration-redirect").attr("href"))
                .isEqualTo("/tasks/" + taskId + "?iteration=1");

        var iter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(iter1Doc.selectFirst("#taskNotesView").text())
                .isEqualTo("Unified homepage with enterprise visual style.");
        assertThat(iter1Doc.select("section[data-iteration-details=1] .js-edit-iteration-note").eachAttr("data-field"))
                .containsExactly("taskNotes", "completionNote");
        assertThat(iter1Doc.select("section[aria-labelledby=taskResourceFilesTitle] .attachment-filename").eachText())
                .containsExactly("design_spec.txt");
        assertThat(iter1Doc.select("section[aria-labelledby=taskResourceLinksTitle] .attachment-filename").eachText())
                .containsExactly("Figma Design");
        assertThat(iter1Doc.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("2");
        assertThat(iter1Doc.selectFirst("#otherIterationsSection [data-other-iteration=2] a.other-iteration-redirect").attr("href"))
                .isEqualTo("/tasks/" + taskId + "?iteration=2");
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId)).hasSize(1);
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(taskId)).hasSize(1);

        Task ordinary = createTask("First iteration task", TaskStatus.YET_TO_START);
        String table = mvc.perform(get("/tasks")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var tableRows = org.jsoup.Jsoup.parse(table).select(".tasks-results tbody tr");
        assertThat(tableRows.select("tr:has(.tasks-name a[href='/tasks/" + taskId + "?iteration=2']) .tasks-iteration-badge").eachText())
                .containsExactly("Reopened · Iteration 2");
        assertThat(tableRows.select("tr:has(.tasks-name a[href='/tasks/" + ordinary.getId() + "']) .tasks-iteration-badge"))
                .isEmpty();

        // 6. Add progress update for Iteration 2 (new history)
        mvc.perform(post("/tasks/{id}/progress", taskId)
                        .param("description", "Refining layout based on client feedback"))
                .andExpect(status().is3xxRedirection());

        // Verify iteration 1 has 1 update, and iteration 2 has 1 update
        assertThat(updates.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, 1)).hasSize(1);
        assertThat(updates.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, 2)).hasSize(1);

        // 7. Render each iteration's task view with its own milestones, updates, notes, and resources.
        String detailIter2 = mvc.perform(get("/tasks/{id}", taskId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(detailIter2).contains("Iteration 2 (Rework)", "Other iterations", "Iteration 1");
        assertThat(org.jsoup.Jsoup.parse(detailIter2).selectFirst("#task-progress-timeline").text())
                .contains("Refining layout based on client feedback")
                .doesNotContain("Completed initial draft mockup");

        String detailIter1 = mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(org.jsoup.Jsoup.parse(detailIter1).selectFirst("#task-progress-timeline").text())
                .contains("Completed initial draft mockup")
                .doesNotContain("Refining layout based on client feedback");
        assertThat(org.jsoup.Jsoup.parse(detailIter1).select("#task-progress-timeline [data-timeline-status=COMPLETED]")).hasSize(1);

        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iteration-two.txt", "text/plain", "v2".getBytes())))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        mvc.perform(post("/tasks/{id}/links", taskId)
                        .param("label", "Iteration Two Spec")
                        .param("url", "https://example.com/spec-v2"))
                .andExpect(flash().attribute("success", "Reference link added"));

        var legacyIteration = iterations.findByTaskIdAndIterationNumber(taskId, 1).orElseThrow();
        legacyIteration.setTaskNotes(null);
        iterations.save(legacyIteration);
        mvc.perform(post("/tasks/{id}/rework", taskId).param("notes", "Follow-up review for iteration three"))
                .andExpect(redirectedUrl("/tasks/" + taskId));

        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iteration-three.txt", "text/plain", "v3".getBytes())))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        mvc.perform(post("/tasks/{id}/links", taskId)
                        .param("label", "Iteration Three Spec")
                        .param("url", "https://example.com/spec-v3"))
                .andExpect(flash().attribute("success", "Reference link added"));

        var latest = mvc.perform(get("/tasks/{id}", taskId)).andExpect(status().isOk()).andReturn();
        var iter3Doc = org.jsoup.Jsoup.parse(latest.getResponse().getContentAsString());
        assertThat(iter3Doc.selectFirst("#taskNotesView").text()).isEqualTo("Follow-up review for iteration three");
        assertThat(iter3Doc.selectFirst("section[data-iteration-details=3] [data-iteration-schedule]").text())
                .contains("No due date");
        assertThat(iter3Doc.select("section[data-iteration-details=3] .attachment-filename").eachText())
                .containsExactly("iteration-three.txt", "Iteration Three Spec");
        assertThat(iter3Doc.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("2", "1");

        var older = mvc.perform(get("/tasks/{id}", taskId).param("iteration", "2")).andExpect(status().isOk()).andReturn();
        var olderPage = org.jsoup.Jsoup.parse(older.getResponse().getContentAsString());
        assertThat(olderPage.selectFirst("#taskNotesView").text()).isEqualTo("Refine the layout for iteration two");
        assertThat(olderPage.select("section[data-iteration-details=2] .attachment-filename").eachText())
                .containsExactly("iteration-two.txt", "Iteration Two Spec");
        assertThat(olderPage.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("3", "1");

        var refreshedIter1 = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(refreshedIter1.text()).contains("Mockup sent for client approval");
        assertThat(refreshedIter1.select("section[data-iteration-details=1] .attachment-filename").eachText())
                .containsExactly("design_spec.txt", "Figma Design");
        String priorDownload = refreshedIter1.selectFirst("section[data-iteration-details=1] a.download-action").attr("href");
        mvc.perform(get(priorDownload)).andExpect(status().isOk()).andExpect(content().string("Specification v1"));
    }

    @Test
    void reworkModalAcceptsOptionalFilesAndLinksForNewIteration() throws Exception {
        Task task = createTask("Task reopened with resources", TaskStatus.COMPLETED);
        MockMultipartFile initialFile = new MockMultipartFile("files", "v1-doc.txt", "text/plain", "v1".getBytes());
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(initialFile))
                .andExpect(status().is3xxRedirection());

        var detail = mvc.perform(get("/tasks/{id}", task.getId())).andExpect(status().isOk()).andReturn();
        var doc = org.jsoup.Jsoup.parse(detail.getResponse().getContentAsString());
        assertThat(doc.selectFirst("#reworkForm").attr("enctype")).isEqualTo("multipart/form-data");
        assertThat(doc.selectFirst("#reworkModal #reworkModalFiles")).isNotNull();
        assertThat(doc.selectFirst("#reworkModal #reworkModalAddFilesBtn")).isNotNull();
        assertThat(doc.selectFirst("#reworkModal #reworkModalAddLinkBtn")).isNotNull();
        assertThat(doc.selectFirst("#reworkModal #reworkModalLinksContainer")).isNotNull();

        // Invalid link rolls back rework cleanly without advancing the iteration
        mvc.perform(multipart("/tasks/{id}/rework", task.getId())
                        .file(new MockMultipartFile("files", "v2-spec.txt", "text/plain", "v2".getBytes()))
                        .param("notes", "Should roll back")
                        .param("linkUrls", "not-a-valid-url")
                        .param("linkLabels", "Broken"))
                .andExpect(redirectedUrl("/tasks/" + task.getId()))
                .andExpect(flash().attributeExists("error"));
        assertThat(tasks.findById(task.getId()).orElseThrow().getIteration()).isEqualTo(1);

        // Valid rework upload attaches files and links to the new iteration
        mvc.perform(multipart("/tasks/{id}/rework", task.getId())
                        .file(new MockMultipartFile("files", "v2-spec.txt", "text/plain", "v2 content".getBytes()))
                        .param("notes", "Rework iteration with assets")
                        .param("plannedDate", LocalDate.now().toString())
                        .param("linkUrls", "https://example.com/rework-spec")
                        .param("linkLabels", "Rework Spec"))
                .andExpect(redirectedUrl("/tasks/" + task.getId()))
                .andExpect(flash().attributeExists("success"));

        Task reworked = tasks.findById(task.getId()).orElseThrow();
        assertThat(reworked.getIteration()).isEqualTo(2);

        var updated = mvc.perform(get("/tasks/{id}", task.getId())).andExpect(status().isOk()).andReturn();
        var updatedDoc = org.jsoup.Jsoup.parse(updated.getResponse().getContentAsString());
        assertThat(updatedDoc.select("section[aria-labelledby=taskResourceFilesTitle] > .task-resource-items .attachment-filename").eachText())
                .containsExactly("v2-spec.txt");
        assertThat(updatedDoc.select("section[aria-labelledby=taskResourceLinksTitle] > .task-resource-items .attachment-filename").eachText())
                .containsExactly("Rework Spec");
        assertThat(updatedDoc.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("1");
        assertThat(updatedDoc.selectFirst("#otherIterationsSection [data-other-iteration=1] a.other-iteration-redirect").attr("href"))
                .isEqualTo("/tasks/" + task.getId() + "?iteration=1");
        var iter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", task.getId()).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(iter1Doc.select("section[data-iteration-details=1] .attachment-filename").eachText())
                .containsExactly("v1-doc.txt");
    }

    @Test
    void oldIterationSupportsEditingNotesUploadingFilesAndAddingLinks() throws Exception {
        Task task = createTask("Task with editable history", TaskStatus.COMPLETED);
        task.setDescription(null);
        task.setCompletionNote(null);
        tasks.save(task);
        mvc.perform(post("/tasks/{id}/rework", task.getId())
                        .param("notes", "Iteration 2 active notes"))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        var initialDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", task.getId()).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        var iter1Section = initialDoc.selectFirst("section[data-iteration-details=1]");
        assertThat(iter1Section.select(".js-edit-iteration-note").eachAttr("data-field"))
                .containsExactly("taskNotes", "completionNote");
        assertThat(iter1Section.selectFirst("[data-task-upload-form]")).isNotNull();
        assertThat(iter1Section.selectFirst("button[data-bs-target='#taskLinkModal'][data-action^='/tasks/" + task.getId() + "/iterations/1/links?']"))
                .isNotNull();

        // Add task notes and completion note to old iteration 1
        mvc.perform(post("/tasks/{id}/iterations/1/edit", task.getId())
                        .param("taskNotes", "Retroactive notes for iteration 1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle"));
        mvc.perform(post("/tasks/{id}/iterations/1/edit", task.getId())
                        .param("completionNote", "Retroactive completion note for iteration 1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle"));

        // Update existing notes on old iteration 1
        mvc.perform(post("/tasks/{id}/iterations/1/edit", task.getId())
                        .param("taskNotes", "Updated notes for iteration 1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle"));

        // Upload file to old iteration 1 via standard form submit and AJAX JSON submit
        mvc.perform(multipart("/tasks/{id}/iterations/1/attachments", task.getId())
                        .file(new MockMultipartFile("files", "old-iter-form.txt", "text/plain", "old-1".getBytes())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle"))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        var ajaxUpload = mvc.perform(multipart("/tasks/{id}/iterations/1/attachments", task.getId())
                        .file(new MockMultipartFile("files", "old-iter-ajax.txt", "text/plain", "old-2".getBytes()))
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();
        assertThat(ajaxUpload.getResponse().getContentAsString())
                .contains("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle");

        // Add reference link to old iteration 1
        mvc.perform(post("/tasks/{id}/iterations/1/links", task.getId())
                        .param("label", "Iteration 1 Archive")
                        .param("url", "https://example.com/iter-1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle"))
                .andExpect(flash().attribute("success", "Reference link added"));

        // Reject out-of-range iteration numbers
        mvc.perform(post("/tasks/{id}/iterations/99/edit", task.getId())
                        .param("taskNotes", "Invalid"))
                .andExpect(status().isNotFound());
        mvc.perform(multipart("/tasks/{id}/iterations/99/attachments", task.getId())
                        .file(new MockMultipartFile("files", "bad.txt", "text/plain", "bad".getBytes())))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        mvc.perform(post("/tasks/{id}/iterations/99/links", task.getId())
                        .param("label", "Bad")
                        .param("url", "https://example.com/bad"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));

        var afterDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", task.getId()).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(afterDoc.selectFirst("section[data-iteration-details]").attr("data-iteration-details"))
                .isEqualTo("1");
        var updatedIter1 = afterDoc.selectFirst("section[data-iteration-details=1]");
        assertThat(updatedIter1.text())
                .contains("Updated notes for iteration 1", "Retroactive completion note for iteration 1");
        assertThat(updatedIter1.select("section[aria-labelledby=taskResourceFilesTitle] .attachment-filename").eachText())
                .containsExactlyInAnyOrder("old-iter-form.txt", "old-iter-ajax.txt");
        assertThat(updatedIter1.select("section[aria-labelledby=taskResourceLinksTitle] .attachment-filename").eachText())
                .containsExactly("Iteration 1 Archive");

        var iter2View = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", task.getId()).param("iteration", "2")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(iter2View.select("section[data-iteration-details=2] .attachment-filename")).isEmpty();
        assertThat(iter2View.selectFirst("#taskNotesView").text()).isEqualTo("Iteration 2 active notes");
    }

    @Test
    void taskTablesLinkEachIterationToItsOwnFold() throws Exception {
        Task task = createTask("Iteration table example", TaskStatus.YET_TO_START);
        LocalDate first = LocalDate.of(2026, 10, 19);
        LocalDate second = first.plusDays(7);
        LocalDate third = second.plusDays(7);
        task.setIteration(3);
        task.setPlannedDate(third);
        task.setDescription("Current iteration notes");
        tasks.save(task);
        for (int number = 1; number <= 3; number++) {
            LocalDate date = first.plusWeeks(number - 1);
            var iteration = new com.productivity.task.entity.TaskIteration();
            iteration.setTask(task);
            iteration.setIterationNumber(number);
            iteration.setStartedAt(date.atTime(9, 0));
            if (number < 3) {
                iteration.setCompletedAt(date.plusDays(1).atTime(17, 0));
                iteration.setTaskNotes("Notes from iteration " + number);
            }
            iterations.save(iteration);
        }

        String taskPath = "/tasks/" + task.getId();
        var list = mvc.perform(get("/tasks").param("query", "Iteration table example"))
                .andExpect(status().isOk()).andExpect(model().attribute("resultCount", 3)).andReturn();
        var table = org.jsoup.Jsoup.parse(list.getResponse().getContentAsString());
        assertThat(table.select(".tasks-name a[href^='" + taskPath + "?iteration=']").eachAttr("href"))
                .containsExactlyInAnyOrder(taskPath + "?iteration=1", taskPath + "?iteration=2", taskPath + "?iteration=3");
        assertThat(table.select(".tasks-row-actions > a.btn")).isEmpty();
        assertThat(table.select("tr[data-past-iteration] .tasks-row-actions .dropdown button.tasks-actions")).hasSize(2);
        assertThat(table.select("tr[data-past-iteration] .tasks-row-actions .dropdown-menu a.dropdown-item").eachText())
                .containsExactly("View iteration", "View iteration");

        for (LocalDate day : List.of(second, second.plusDays(1))) {
            var datedList = mvc.perform(get("/tasks").param("from", day.toString()).param("to", day.toString())
                            .param("status", "COMPLETED"))
                    .andExpect(status().isOk()).andExpect(model().attribute("resultCount", 1)).andReturn();
            assertThat(org.jsoup.Jsoup.parse(datedList.getResponse().getContentAsString())
                    .select(".tasks-name a[href^='" + taskPath + "?iteration=']").eachAttr("href"))
                    .containsExactly(taskPath + "?iteration=2");
        }

        for (LocalDate day : List.of(first, first.plusDays(1))) {
            var dashboard = mvc.perform(get("/dashboard").param("date", day.toString())).andExpect(status().isOk()).andReturn();
            assertThat(org.jsoup.Jsoup.parse(dashboard.getResponse().getContentAsString())
                    .select("#dashboardTaskList .tasks-name a[href^='" + taskPath + "?iteration=']").eachAttr("href"))
                    .containsExactly(taskPath + "?iteration=1");
        }

        var detail = mvc.perform(get(taskPath).param("iteration", "2")).andExpect(status().isOk()).andReturn();
        var document = org.jsoup.Jsoup.parse(detail.getResponse().getContentAsString());
        assertThat(document.selectFirst("#task-progress-timeline .task-detail-timeline-iteration").text())
                .isEqualTo("Iteration 2");
        assertThat(document.selectFirst("section[data-iteration-details=2] .task-iteration-card-header .task-detail-iteration").text())
                .isEqualTo("Iteration 2");
        assertThat(document.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("3", "1");
        assertThat(document.select("#otherIterationsSection a.other-iteration-redirect").eachAttr("href"))
                .containsExactly(taskPath + "?iteration=3", taskPath + "?iteration=1");
    }

    @Test
    void deleteIterationRemovesPastOrCurrentIterationAndGuardsSingleIteration() throws Exception {
        Task task = createTask("Task with deletable iterations", TaskStatus.IN_PROGRESS);
        Long taskId = task.getId();
        LocalDateTime iter1Start = task.getCreatedAt();
        task.setDescription("Notes v1");
        task.setTotalTimeSpentSeconds(3600L);
        tasks.save(task);
        timeLogs.save(new com.productivity.task.entity.TaskTimeLog(
                task, iter1Start.minusMinutes(10), iter1Start.minusMinutes(5), 3600L, "Session v1"));

        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iter1-file.txt", "text/plain", "f1".getBytes())))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        mvc.perform(post("/tasks/{id}/links", taskId)
                        .param("label", "Iter 1 Link")
                        .param("url", "https://example.com/1"))
                .andExpect(flash().attribute("success", "Reference link added"));
        mvc.perform(post("/tasks/{id}/status", taskId)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Done v1"))
                .andExpect(status().is3xxRedirection());

        // Start Iteration 2 and complete it
        mvc.perform(post("/tasks/{id}/rework", taskId)
                        .param("notes", "Notes v2"))
                .andExpect(redirectedUrl("/tasks/" + taskId));
        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iter2-file.txt", "text/plain", "f2".getBytes())))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        mvc.perform(post("/tasks/{id}/links", taskId)
                        .param("label", "Iter 2 Link")
                        .param("url", "https://example.com/2"))
                .andExpect(flash().attribute("success", "Reference link added"));
        mvc.perform(post("/tasks/{id}/progress", taskId)
                        .param("description", "Finished v2"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/status", taskId)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Done v2"))
                .andExpect(status().is3xxRedirection());

        // Start Iteration 3 (current active)
        mvc.perform(post("/tasks/{id}/rework", taskId)
                        .param("notes", "Notes v3"))
                .andExpect(redirectedUrl("/tasks/" + taskId));
        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iter3-file.txt", "text/plain", "f3".getBytes())))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        mvc.perform(post("/tasks/{id}/progress", taskId)
                        .param("description", "Progress v3"))
                .andExpect(status().is3xxRedirection());
        Task currentTask = tasks.findById(taskId).orElseThrow();
        timeLogs.save(new com.productivity.task.entity.TaskTimeLog(
                currentTask, LocalDateTime.now().plusMinutes(1), LocalDateTime.now().plusMinutes(11), 600L, null));
        currentTask.setTotalTimeSpentSeconds(currentTask.getTotalTimeSpentSeconds() + 600L);
        tasks.save(currentTask);

        // UI checks: each iteration's view + /tasks dropdowns expose delete iteration actions
        var detailDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId)).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(detailDoc.select("form[data-delete-iteration-form]")).hasSize(1);
        assertThat(detailDoc.selectFirst("form[data-delete-iteration-form]").attr("action"))
                .isEqualTo("/tasks/" + taskId + "/iterations/3/delete");
        assertThat(detailDoc.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("2", "1");
        var detailIter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(detailIter1Doc.selectFirst("form[data-delete-iteration-form]").attr("action"))
                .isEqualTo("/tasks/" + taskId + "/iterations/1/delete");

        var listDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks").param("query", "Task with deletable iterations")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(listDoc.select("form[action='/tasks/" + taskId + "/iterations/1/delete']")).hasSize(1);
        assertThat(listDoc.select("form[action='/tasks/" + taskId + "/iterations/2/delete']")).hasSize(1);
        assertThat(listDoc.select("form[action='/tasks/" + taskId + "/iterations/3/delete']")).hasSize(1);

        // Delete Iteration 1 -> remaining iterations shift to 1 (old 2) and 2 (old 3)
        mvc.perform(post("/tasks/{id}/iterations/1/delete", taskId))
                .andExpect(redirectedUrl("/tasks/" + taskId + "#taskNotesTitle"))
                .andExpect(flash().attribute("success", "Iteration 1 deleted"));

        Task afterFirstDelete = tasks.findById(taskId).orElseThrow();
        assertThat(afterFirstDelete.getIteration()).isEqualTo(2);
        assertThat(afterFirstDelete.getTotalTimeSpentSeconds()).isEqualTo(600L);
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(taskId)).hasSize(1);
        assertThat(updates.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, 1))
                .singleElement().satisfies(u -> assertThat(u.getDescription()).isEqualTo("Finished v2"));
        assertThat(updates.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, 2))
                .singleElement().satisfies(u -> assertThat(u.getDescription()).isEqualTo("Progress v3"));

        var afterIter2Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId)).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(afterIter2Doc.select("#otherIterationsSection [data-other-iteration]").eachAttr("data-other-iteration"))
                .containsExactly("1");
        assertThat(afterIter2Doc.select("section[data-iteration-details=2]").text())
                .contains("Notes v3", "iter3-file.txt");

        var afterIter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(afterIter1Doc.select("section[data-iteration-details=1]").text())
                .contains("Notes v2", "Done v2", "iter2-file.txt", "Iter 2 Link")
                .doesNotContain("Notes v1", "Done v1", "iter1-file.txt", "Iter 1 Link");

        // Delete current Iteration 2 (old 3) via /tasks table redirect -> reverts to Iteration 1 (COMPLETED)
        mvc.perform(post("/tasks/{id}/iterations/2/delete", taskId)
                        .param("redirectUrl", "/tasks"))
                .andExpect(redirectedUrl("/tasks"))
                .andExpect(flash().attribute("success", "Iteration 2 deleted"));

        Task reverted = tasks.findById(taskId).orElseThrow();
        assertThat(reverted.getIteration()).isEqualTo(1);
        assertThat(reverted.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(reverted.getDescription()).isEqualTo("Notes v2");
        assertThat(reverted.getCompletionNote()).isEqualTo("Done v2");
        assertThat(reverted.getTotalTimeSpentSeconds()).isZero();
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(taskId)).isEmpty();
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId))
                .singleElement().satisfies(file -> assertThat(file.getOriginalName()).isEqualTo("iter2-file.txt"));
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(taskId))
                .singleElement().satisfies(link -> assertThat(link.getLabel()).isEqualTo("Iter 2 Link"));

        // Guard: single remaining iteration cannot be deleted and controls are hidden
        var singleDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId)).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(singleDoc.select("form[data-delete-iteration-form]")).isEmpty();
        mvc.perform(post("/tasks/{id}/iterations/1/delete", taskId))
                .andExpect(redirectedUrl("/tasks/" + taskId))
                .andExpect(flash().attributeExists("error"));
        assertThat(tasks.findById(taskId)).isPresent();
    }

    @Test
    void boardRendersDraggableCardsAndGripIcons() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Implement drag and drop", TaskStatus.YET_TO_START);

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("draggable=\"true\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-task-id=\"" + task.getId() + "\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-task-status=\"YET_TO_START\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("icons.svg#grip")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("status-actions")));
        var board = mvc.perform(get("/board")).andExpect(status().isOk()).andReturn();
        assertThat(org.jsoup.Jsoup.parse(board.getResponse().getContentAsString())
                .select(".task-card[data-task-id=" + task.getId() + "] .task-card-title [data-board-iteration]").eachText())
                .containsExactly("Iteration 1");
    }

    @Test
    void boardHeadingAndTimersRender() throws Exception {
        if (!hasBoard()) return;
        createTask("Board summary test", TaskStatus.IN_PROGRESS);

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("board-banner"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("board-heading")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-labelledby=\"boardTimerTitle\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Active timers (0)")))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder("id=\"boardTimerCandidateDropdown\"", "Add task to timer", "id=\"boardTimerCandidateMenu\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("board-controls-toolbar")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("column-yet-to-start")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("column-in-progress")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("column-completed")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("column-blocked"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Blocked")));
    }

    @Test
    void boardShowsTrashedTasksReadOnlyOnEarlierDates() throws Exception {
        if (!hasBoard()) return;
        LocalDate yesterday = LocalDate.now().minusDays(1);
        Task task = createTask("Still in yesterday’s board", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(yesterday);
        tasks.save(task);
        mvc.perform(post("/tasks/{id}/delete", task.getId())).andExpect(status().is3xxRedirection());
        var page = org.jsoup.Jsoup.parse(mvc.perform(get("/board").param("date", yesterday.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var card = page.selectFirst(".task-card[data-task-id='" + task.getId() + "']");
        assertThat(card).isNotNull();
        assertThat(card.attr("data-task-url")).isEqualTo("/trash/" + task.getId());
        assertThat(card.select("[data-board-action-toggle]")).isEmpty();
        assertThat(card.text()).contains("In Trash");
        assertThat(taskService.forBoard(LocalDate.now())).noneMatch(item -> task.getId().equals(item.getId()));
    }

    @Test
    void categoryBoardReorderKeepsUnfilteredOrder() throws Exception {
        if (!hasBoard()) return;
        Task first = createTask("First category card", TaskStatus.YET_TO_START);
        Task second = createTask("Second category card", TaskStatus.YET_TO_START);
        String date = first.getPlannedDate().toString();
        mvc.perform(post("/tasks/{id}/progress", second.getId()).param("date", date)
                        .param("expectedStatus", "YET_TO_START").param("status", "YET_TO_START")
                        .param("boardCategory", category.getId().toString()).param("before", first.getId().toString())
                        .accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(get("/board").param("category", category.getId().toString()))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(second.getName(), first.getName())));
        mvc.perform(get("/board"))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(first.getName(), second.getName())));
    }

    @Test
    void boardKeepsHistoricalDetailsWhenTaskIsRescheduled() throws Exception {
        if (!hasBoard()) return;
        LocalDate past = LocalDate.now().minusDays(2);
        Task task = createTask("Original board name", TaskStatus.YET_TO_START);
        task.setPlannedDate(past);
        tasks.save(task);

        mvc.perform(post("/tasks/save").param("id", task.getId().toString())
                        .param("name", "Renamed and rescheduled").param("plannedDate", LocalDate.now().plusDays(1).toString())
                        .param("categoryId", category.getId().toString()).param("status", "YET_TO_START").param("priority", "HIGH"))
                .andExpect(status().is3xxRedirection());
        assertThat(taskService.forBoard(past)).filteredOn(card -> task.getId().equals(card.getId()))
                .singleElement().satisfies(card -> {
                    assertThat(card.getName()).isEqualTo("Original board name");
                    assertThat(card.getPlannedDate()).isEqualTo(past);
                    assertThat(card.getPriority()).isEqualTo(Priority.MEDIUM);
                });
    }

    @Test
    void boardCanStopAndResumeRolloverWithoutTrashingTheTask() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Optional carryover", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(LocalDate.now().minusDays(1));
        tasks.save(task);
        mvc.perform(post("/tasks/{id}/rollover", task.getId()).param("enabled", "false"))
                .andExpect(status().is3xxRedirection());
        assertThat(taskService.forBoard(LocalDate.now())).noneMatch(card -> task.getId().equals(card.getId()));
        assertThat(taskService.forBoard(task.getPlannedDate())).anyMatch(card -> task.getId().equals(card.getId()));
        assertThat(tasks.findById(task.getId()).orElseThrow().isArchived()).isFalse();
        var taskList = org.jsoup.Jsoup.parse(mvc.perform(get("/tasks"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(taskList.select(".tasks-rollover-badge").text()).isEqualTo("Rollover paused");
        var resumeForm = taskList.selectFirst(".dropdown-menu form[action='/tasks/" + task.getId() + "/rollover']");
        assertThat(resumeForm).isNotNull();
        assertThat(resumeForm.select("button").text()).isEqualTo("Resume rollover");
        assertThat(resumeForm.select("button svg use").attr("href")).endsWith("/images/icons.svg#arrow");
        assertThat(resumeForm.select("input[name=enabled]").val()).isEqualTo("true");
        mvc.perform(get("/board")).andExpect(content().string(org.hamcrest.Matchers.not(
                org.hamcrest.Matchers.containsString("id=\"pausedRollover\""))));
        mvc.perform(post("/tasks/{id}/rollover", task.getId()).param("enabled", "true")
                        .param("redirectUrl", resumeForm.select("input[name=redirectUrl]").val()))
                .andExpect(redirectedUrl("/tasks"));
        assertThat(taskService.forBoard(LocalDate.now())).anyMatch(card -> task.getId().equals(card.getId()));
        var resumedTaskList = org.jsoup.Jsoup.parse(mvc.perform(get("/tasks"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(resumedTaskList.select(".tasks-rollover-badge")).isEmpty();
        assertThat(resumedTaskList.select(".dropdown-menu form[action='/tasks/" + task.getId() + "/rollover']")).isEmpty();
    }

    @Test
    void boardQuickAddUsesItsHistoricalAsOfTime() throws Exception {
        if (!hasBoard()) return;
        LocalDate past = LocalDate.now().minusDays(1);
        mvc.perform(post("/tasks/save").param("name", "Quick add at historical time")
                        .param("plannedDate", past.toString()).param("boardAsOf", "09:00")
                        .param("categoryId", category.getId().toString()).param("initialStatus", "IN_PROGRESS")
                        .param("priority", "MEDIUM"))
                .andExpect(status().is3xxRedirection());
        assertThat(taskService.forBoard(past, java.time.LocalTime.NOON))
                .filteredOn(card -> "Quick add at historical time".equals(card.getName())).singleElement()
                .extracting(Task::getStatus).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void boardTaskMoveApiEndpointUpdatesStatusAndReturnsJson() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Drag task across columns", TaskStatus.YET_TO_START);

        mvc.perform(post("/board/tasks/{id}/move", task.getId())
                        .param("status", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.id").value(task.getId()))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.statusLabel").value("In progress"));

        Task inProgress = tasks.findById(task.getId()).orElseThrow();
        assertThat(inProgress.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);

        mvc.perform(post("/board/tasks/{id}/move", task.getId())
                        .param("status", "COMPLETED")
                        .param("completionNote", "Moved directly to done"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.statusLabel").value("Completed"));

        Task completed = tasks.findById(task.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.getCompletedAt()).isNotNull();
    }

    @Test
    void boardStatusPopupSavesDetailsAndRejectsAnOutdatedStatus() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Complete directly from the daily board", TaskStatus.YET_TO_START);
        String date = task.getPlannedDate().toString();
        LocalDateTime recordedAt = task.getPlannedDate().atTime(10, 35);

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(new MockMultipartFile("files", "review.txt", "text/plain", "review".getBytes()))
                        .param("status", "COMPLETED").param("expectedStatus", "YET_TO_START").param("date", date)
                        .param("description", "Review finished").param("reminder", "Share the result")
                        .param("recordedAt", recordedAt.toString()).param("linkUrls", "https://example.com/review")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(tasks.findById(task.getId()).orElseThrow().getCompletionNote()).isEqualTo("Review finished");
        var progress = updates.findByTaskIdOrderByRecordedAtDesc(task.getId());
        assertThat(progress).singleElement().satisfies(update -> {
            assertThat(update.getReminder()).isEqualTo("Share the result");
            assertThat(update.getRecordedAt()).isEqualTo(recordedAt);
        });
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(progress.get(0).getId())).hasSize(1);
        assertThat(links.findByProgressUpdateIdOrderByCreatedAtDesc(progress.get(0).getId())).hasSize(1);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.COMPLETED)
                .singleElement()
                .satisfies(event -> assertThat(event.getProgressUpdateId()).isEqualTo(progress.get(0).getId()));
        String detailHtml = mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var detail = org.jsoup.Jsoup.parse(detailHtml);
        assertThat(detail.select("[data-note-text]").stream()
                .filter(note -> note.ownText().equals("Review finished")).toList()).hasSize(1);
        assertThat(detail.select("[data-timeline-card][data-timeline-status=COMPLETED]")).hasSize(1);
        assertThat(detailHtml).doesNotContain(">Progress update<");

        mvc.perform(post("/tasks/{id}/progress", task.getId())
                        .param("status", "IN_PROGRESS").param("expectedStatus", "YET_TO_START").param("date", date)
                        .header("Accept", "application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.COMPLETED);
    }

    @Test
    void pastBoardCorrectionDoesNotStopALiveTimer() throws Exception {
        if (!hasBoard()) return;
        LocalDate yesterday = LocalDate.now().minusDays(1);
        Task task = createTask("Keep the live timer running", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(yesterday);
        tasks.save(task);
        taskService.startTimer(task.getId());
        mvc.perform(post("/tasks/{id}/progress", task.getId()).param("date", yesterday.toString())
                        .param("expectedStatus", "IN_PROGRESS").param("status", "COMPLETED")
                        .param("recordedAt", yesterday.atTime(10, 0).toString()).accept("application/json"))
                .andExpect(status().isBadRequest());
        assertThat(tasks.findById(task.getId()).orElseThrow().getTimerStatus().name()).isEqualTo("RUNNING");
    }

    @Test
    void pastBoardForwardCorrectionPreservesLaterCompletion() throws Exception {
        if (!hasBoard()) return;
        LocalDate earlier = LocalDate.now().minusDays(2);
        Task task = createTask("Correct an earlier status", TaskStatus.YET_TO_START);
        task.setPlannedDate(earlier);
        tasks.save(task);
        LocalDateTime finishedAt = earlier.plusDays(1).atTime(10, 0);
        mvc.perform(post("/tasks/{id}/progress", task.getId()).param("status", "COMPLETED")
                        .param("recordedAt", finishedAt.toString()).accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(post("/tasks/{id}/progress", task.getId()).param("date", earlier.toString())
                        .param("expectedStatus", "YET_TO_START").param("status", "IN_PROGRESS")
                        .param("recordedAt", earlier.atTime(10, 0).toString()).accept("application/json"))
                .andExpect(status().isOk());

        assertThat(taskService.forBoard(earlier)).filteredOn(card -> card.getId().equals(task.getId()))
                .singleElement().satisfies(card -> assertThat(card.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS));
        assertThat(tasks.findById(task.getId()).orElseThrow().getCompletedAt()).isEqualTo(finishedAt);
    }

    @Test
    void pastBoardUndoAndReworkDiscardLaterStatusChanges() throws Exception {
        if (!hasBoard()) return;
        LocalDate earlier = LocalDate.now().minusDays(2);
        LocalDateTime cutoff = earlier.atTime(14, 0);
        for (String transition : List.of("REMOVE_COMPLETION", "REOPEN")) {
            Task task = createTask("Past board " + transition, TaskStatus.IN_PROGRESS);
            task.setPlannedDate(earlier.minusDays(1));
            tasks.save(task);
            boolean rework = transition.equals("REOPEN");
            LocalDateTime completedAt = rework ? earlier.atTime(16, 0) : earlier.plusDays(1).atTime(10, 0);
            mvc.perform(post("/tasks/{id}/progress", task.getId())
                            .param("status", "COMPLETED")
                            .param("recordedAt", completedAt.toString())
                            .accept("application/json"))
                    .andExpect(status().isOk());

            mvc.perform(post("/tasks/{id}/progress", task.getId())
                            .param("date", earlier.toString()).param("recordedAt", cutoff.toString())
                            .param("expectedStatus", rework ? "COMPLETED" : "IN_PROGRESS")
                            .param("status", "YET_TO_START").param("completionTransition", transition)
                            .accept("application/json"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("YET_TO_START"));

            Task saved = tasks.findById(task.getId()).orElseThrow();
            assertThat(saved.getIteration()).isEqualTo(rework ? 2 : 1);
            assertThat(saved.getPlannedDate()).isEqualTo(rework ? earlier : earlier.minusDays(1));
            assertThat(saved.getCompletedAt()).isNull();
            assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                    .noneMatch(event -> event.getAction() == TaskActivity.Action.COMPLETED)
                    .anyMatch(event -> event.getOccurredAt().equals(cutoff)
                            && event.getStatus() == TaskStatus.YET_TO_START);
        }
    }

    @Test
    void creationInProgressRecordsYetToStartFirst() {
        Task task = new Task();
        task.setName("Start on creation");
        task.setCategory(category);
        task.setPlannedDate(LocalDate.now());
        task.setPriority(Priority.MEDIUM);
        Task saved = taskService.save(task, TaskStatus.IN_PROGRESS, null);

        assertThat(saved.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(saved.getId()))
                .satisfiesExactly(started -> {
                    assertThat(started.getAction()).isEqualTo(TaskActivity.Action.STATUS_CHANGED);
                    assertThat(started.getPreviousStatus()).isEqualTo(TaskStatus.YET_TO_START);
                    assertThat(started.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
                }, created -> {
                    assertThat(created.getAction()).isEqualTo(TaskActivity.Action.CREATED);
                    assertThat(created.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
                });
    }

    @Test
    void boardUndoCanMoveToStatusTheTaskHasNeverHad() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Started directly in progress", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/progress", task.getId())
                        .param("date", task.getPlannedDate().toString())
                        .param("recordedAt", LocalDateTime.now().toString())
                        .param("expectedStatus", "IN_PROGRESS").param("status", "YET_TO_START")
                        .param("completionTransition", "REMOVE_COMPLETION").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("YET_TO_START"));
        assertThat(tasks.findById(task.getId()).orElseThrow().getIteration()).isEqualTo(task.getIteration());
    }

    @ParameterizedTest
    @CsvSource({"REMOVE_COMPLETION, IN_PROGRESS, 1, false", "REOPEN, YET_TO_START, 2, false",
            "REMOVE_COMPLETION, IN_PROGRESS, 1, true", "REOPEN, YET_TO_START, 2, true"})
    void pastBoardMoveRequiresConfirmationBeforeDeletingNewerIterations(
            String transition, String resultingStatus, int resultingIteration, boolean archive) throws Exception {
        if (!hasBoard()) return;
        LocalDate day = LocalDate.now().minusDays(1);
        Task task = createTask("Confirm newer iteration removal", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(day);
        tasks.save(task);
        mvc.perform(post("/tasks/{id}/progress", task.getId()).param("status", "COMPLETED")
                        .param("recordedAt", day.atTime(10, 0).toString()).accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(post("/tasks/{id}/rework", task.getId()).param("plannedDate", LocalDate.now().toString()))
                .andExpect(status().is3xxRedirection());

        Long newerIterationId = iterations.findByTaskIdAndIterationNumber(task.getId(), 2).orElseThrow().getId();
        Task live = tasks.findById(task.getId()).orElseThrow();
        LocalDateTime retainedStart = day.atTime(15, 0);
        TaskTimeLog retained = new TaskTimeLog(live, retainedStart, retainedStart.plusMinutes(10), 600, "Keep this work");
        retained.setIterationNumber(1);
        timeLogs.save(retained);
        LocalDateTime laterStart = taskService.iterationStartMap(task.getId()).get(2).plusMinutes(1);
        TaskTimeLog removed = new TaskTimeLog(live, laterStart, laterStart.plusMinutes(5), 300, "Remove this work");
        removed.setIterationNumber(2);
        timeLogs.save(removed);

        var move = post("/tasks/{id}/progress", task.getId()).param("date", day.toString())
                .param("recordedAt", day.atTime(14, 0).toString()).param("expectedStatus", "COMPLETED")
                .param("status", "IN_PROGRESS").param("completionTransition", transition)
                .accept("application/json");
        mvc.perform(move).andExpect(status().isBadRequest());
        assertThat(tasks.findById(task.getId()).orElseThrow().getIteration()).isEqualTo(2);

        String preview = mvc.perform(get("/tasks/{id}/progress/iteration-removal", task.getId())
                        .param("retainThrough", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sessions").value(1))
                .andExpect(jsonPath("$.seconds").value(300)).andReturn().getResponse().getContentAsString();
        String staleRevision = com.jayway.jsonpath.JsonPath.read(preview, "$.revision");
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(new MockMultipartFile("files", "archive.txt", "text/plain", "Preserved archive content".getBytes()))
                        .param("linkUrls", "https://example.com/archived-work")
                        .param("description", "Added after the deletion preview")
                        .param("recordedAt", laterStart.toString()).accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(post("/tasks/{id}/progress", task.getId()).param("date", day.toString())
                        .param("recordedAt", day.atTime(14, 0).toString()).param("expectedStatus", "COMPLETED")
                        .param("status", "IN_PROGRESS").param("completionTransition", transition)
                        .param("expectedBoardIteration", "1").param("expectedLatestIteration", "2")
                        .param("iterationRemovalRevision", staleRevision).accept("application/json"))
                .andExpect(status().isBadRequest());
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())).hasSize(2);
        String refreshedPreview = mvc.perform(get("/tasks/{id}/progress/iteration-removal", task.getId())
                        .param("retainThrough", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.updates").value(1))
                .andReturn().getResponse().getContentAsString();
        String revision = com.jayway.jsonpath.JsonPath.read(refreshedPreview, "$.revision");
        mvc.perform(move.param("expectedBoardIteration", "1").param("expectedLatestIteration", "2")
                        .param("iterationRemovalRevision", revision).param("archiveNewerIterations", Boolean.toString(archive)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(resultingStatus));
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())).singleElement()
                .satisfies(session -> {
                    assertThat(session.getId()).isEqualTo(retained.getId());
                    assertThat(session.getIterationNumber()).isEqualTo(1);
                });
        if (archive) {
            assertThat(taskService.iterationArchives(task.getId())).singleElement().satisfies(archived -> {
                assertThat(archived.isArchived()).isTrue();
                assertThat(archived.getTotalTimeSpentSeconds()).isEqualTo(300);
                assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(archived.getId())).singleElement()
                        .satisfies(session -> assertThat(session.getId()).isEqualTo(removed.getId()));
                assertThat(updates.findByTaskIdOrderByRecordedAtDesc(archived.getId())).singleElement()
                        .satisfies(update -> {
                            assertThat(update.getDescription()).isEqualTo("Added after the deletion preview");
                            assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId())).singleElement()
                                    .satisfies(file -> assertThat(file.getTaskId()).isEqualTo(archived.getId()));
                            assertThat(links.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId())).singleElement()
                                    .satisfies(link -> assertThat(link.getTaskId()).isEqualTo(archived.getId()));
                        });
            });
            mvc.perform(get("/tasks/{id}", task.getId())).andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("Archived work")));
            Task archiveTask = taskService.iterationArchives(task.getId()).get(0);
            mvc.perform(get("/tasks/{id}", task.getId()).param("iterationId", newerIterationId.toString()))
                    .andExpect(redirectedUrl("/tasks/" + archiveTask.getId() + "?iterationId=" + newerIterationId));
            mvc.perform(post("/tasks/{id}/unarchive", archiveTask.getId()))
                    .andExpect(flash().attributeExists("error"));
            assertThat(tasks.findById(archiveTask.getId()).orElseThrow().isArchived()).isTrue();
            mvc.perform(post("/tasks/{id}/delete", archiveTask.getId())).andExpect(status().is3xxRedirection());
            mvc.perform(post("/tasks/{id}/undo-delete", archiveTask.getId())).andExpect(status().is3xxRedirection());
            assertThat(taskService.iterationArchives(task.getId())).extracting(Task::getId).containsExactly(archiveTask.getId());
            assertThat(iterations.findByTaskIdAndIterationNumber(archiveTask.getId(), 1)).get()
                    .satisfies(archived -> {
                        assertThat(archived.getId()).isEqualTo(newerIterationId);
                        assertThat(archived.getOriginalIterationNumber()).isEqualTo(2);
                    });
            assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(archiveTask.getId())).singleElement()
                    .satisfies(restored -> {
                        assertThat(restored.getDurationSeconds()).isEqualTo(300);
                        assertThat(restored.getIterationNumber()).isEqualTo(1);
                    });
            mvc.perform(get("/tasks/{id}", task.getId()).param("iterationId", newerIterationId.toString()))
                    .andExpect(redirectedUrl("/tasks/" + archiveTask.getId() + "?iterationId=" + newerIterationId));
        }
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .anyMatch(event -> event.getAction() == TaskActivity.Action.ROLLBACK);
        Task saved = tasks.findById(task.getId()).orElseThrow();
        assertThat(saved.getIteration()).isEqualTo(resultingIteration);
        if (resultingIteration == 2) {
            assertThat(taskService.iterationStartMap(saved.getId()).get(2)).isEqualTo(day.atTime(14, 0));
        } else {
            assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                    .noneMatch(event -> event.getAction() == TaskActivity.Action.COMPLETED);
        }
    }

    @Test
    void pastBoardAsOfTimeCanTargetAnEarlierIterationOnTheSameDay() throws Exception {
        if (!hasBoard()) return;
        LocalDate day = LocalDate.now().minusDays(1);
        Task task = createTask("Two iterations on the same day", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(day);
        tasks.save(task);
        taskService.updateStatus(task.getId(), TaskStatus.COMPLETED, null, day.atTime(10, 0));
        taskService.updateStatus(task.getId(), TaskStatus.YET_TO_START, null, day.atTime(14, 0));

        var earlier = org.jsoup.Jsoup.parse(mvc.perform(get("/board").param("date", day.toString()).param("asOf", "12:00"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .selectFirst(".task-card[data-task-id='" + task.getId() + "']");
        assertThat(earlier).isNotNull();
        assertThat(earlier.attr("data-board-iteration")).isEqualTo("1");
        assertThat(earlier.attr("data-latest-iteration")).isEqualTo("2");
        assertThat(earlier.attr("data-task-status")).isEqualTo("COMPLETED");

        String preview = mvc.perform(get("/tasks/{id}/progress/iteration-removal", task.getId())
                        .param("retainThrough", "1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String revision = com.jayway.jsonpath.JsonPath.read(preview, "$.revision");
        mvc.perform(post("/tasks/{id}/progress", task.getId()).param("date", day.toString())
                        .param("boardAsOf", "12:00").param("recordedAt", day.atTime(12, 0).toString())
                        .param("expectedStatus", "COMPLETED").param("status", "IN_PROGRESS")
                        .param("completionTransition", "REMOVE_COMPLETION").param("expectedBoardIteration", "1")
                        .param("expectedLatestIteration", "2").param("iterationRemovalRevision", revision)
                        .accept("application/json"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        assertThat(tasks.findById(task.getId()).orElseThrow().getIteration()).isEqualTo(1);
    }

    @Test
    void pastBoardUndoRemovesEarlierCompletionOnTheSelectedDay() throws Exception {
        if (!hasBoard()) return;
        LocalDate day = LocalDate.now().minusDays(1);
        Task task = createTask("Undo earlier completion", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(day);
        tasks.save(task);
        mvc.perform(post("/tasks/{id}/progress", task.getId())
                        .param("status", "COMPLETED").param("recordedAt", day.atTime(10, 0).toString())
                        .accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(post("/tasks/{id}/progress", task.getId())
                        .param("date", day.toString()).param("recordedAt", day.atTime(14, 0).toString())
                        .param("expectedStatus", "COMPLETED").param("status", "IN_PROGRESS")
                        .param("completionTransition", "REMOVE_COMPLETION").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        assertThat(taskService.forBoard(day)).filteredOn(card -> card.getId().equals(task.getId()))
                .singleElement().satisfies(card -> assertThat(card.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS));
        assertThat(tasks.findById(task.getId()).orElseThrow().getCompletedAt()).isNull();
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .noneMatch(event -> event.getAction() == TaskActivity.Action.COMPLETED);
    }

    @Test
    void boardPersistsDropPositionWithinAndAcrossColumns() throws Exception {
        if (!hasBoard()) return;
        Task first = createTask("First pending card", TaskStatus.YET_TO_START);
        Task second = createTask("Second pending card", TaskStatus.YET_TO_START);
        Task moving = createTask("Moving active card", TaskStatus.IN_PROGRESS);
        String date = first.getPlannedDate().toString();

        mvc.perform(post("/board/tasks/{id}/move", second.getId())
                        .param("date", date)
                        .param("status", "YET_TO_START")
                        .param("before", first.getId().toString()))
                .andExpect(status().isOk());
        mvc.perform(post("/board/tasks/{id}/move", moving.getId())
                        .param("date", date)
                        .param("status", "YET_TO_START")
                        .param("after", second.getId().toString()))
                .andExpect(status().isOk());

        mvc.perform(get("/board").param("date", date))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "Second pending card", "Moving active card", "First pending card")));
        assertThat(tasks.findById(moving.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.YET_TO_START);
    }

    @Test
    void pastBoardLinksToItsIterationAndShowsOnlyWorkRecordedByThatDay() throws Exception {
        if (!hasBoard()) return;
        LocalDate yesterday = LocalDate.now().minusDays(1);
        Task task = createTask("Historical card snapshot", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(yesterday);
        tasks.save(task);
        Long id = task.getId();
        timeLogs.save(new TaskTimeLog(task, yesterday.atTime(10, 0), yesterday.atTime(10, 15), 900, "First work"));
        mvc.perform(post("/tasks/{id}/progress", id).param("status", "COMPLETED")
                        .param("recordedAt", yesterday.atTime(11, 0).toString()).accept("application/json"))
                .andExpect(status().isOk());
        mvc.perform(post("/tasks/{id}/rework", id).param("plannedDate", LocalDate.now().toString()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/status", id).param("status", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/timer/start", id).accept("application/json"))
                .andExpect(status().isOk());

        var page = org.jsoup.Jsoup.parse(mvc.perform(get("/board").param("date", yesterday.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var card = page.selectFirst(".task-card[data-task-id='" + id + "']");
        assertThat(card).isNotNull();
        assertThat(card.selectFirst(".task-card-title a").attr("href"))
                .startsWith("/tasks/" + id + "?iteration=1&").contains("iterationId=", "boardDate=" + yesterday);
        assertThat(card.selectFirst("a.dropdown-item[href*='?iteration=1']")).isNotNull();
        assertThat(card.attr("data-timer-status")).isEqualTo("STOPPED");
        assertThat(card.attr("data-total-seconds")).isEqualTo("900");
        assertThat(card.attr("draggable")).isEqualTo("true");
        assertThat(card.attr("data-board-iteration")).isEqualTo("1");
        assertThat(card.attr("data-latest-iteration")).isEqualTo("2");
        assertThat(card.select(".drag-handle")).hasSize(1);
        assertThat(card.select(".drag-handle[tabindex], [data-board-reorder]")).isEmpty();

        mvc.perform(post("/board/tasks/{id}/move", id).param("date", yesterday.toString())
                        .param("status", "IN_PROGRESS").param("before", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Cards cannot be reordered on a past board."));
    }

    @Test
    void historySessionStatusStaysInProgressAfterCompletion() throws Exception {
        if (!applicationContext.containsBean("historyController")) return;
        Task task = createTask("Session status history", TaskStatus.YET_TO_START);
        Long id = task.getId();
        LocalDateTime started = LocalDate.now().minusDays(1).atTime(10, 0);
        mvc.perform(post("/tasks/{id}/progress", id).param("status", "IN_PROGRESS")
                        .param("recordedAt", started.toString()).accept("application/json"))
                .andExpect(status().isOk());
        timeLogs.save(new TaskTimeLog(task, started.plusMinutes(5), started.plusMinutes(15), 600, "Earlier work"));
        mvc.perform(post("/tasks/{id}/progress", id).param("status", "COMPLETED")
                        .param("recordedAt", started.plusHours(1).toString()).accept("application/json"))
                .andExpect(status().isOk());

        mvc.perform(get("/history").param("query", task.getName()).param("action", "SESSION")
                        .param("status", "IN_PROGRESS").param("tab", "details"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Earlier work")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<dt>Status at the time</dt><dd>In progress</dd>")));
        mvc.perform(get("/history").param("query", task.getName()).param("action", "SESSION")
                        .param("status", "COMPLETED"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Earlier work"))));
    }

    @Test
    void blockedTasksStayOnTheirBoardDayWithoutCarryingOver() {
        if (!hasBoard()) return;
        LocalDate today = LocalDate.now();
        LocalDate yesterday = today.minusDays(1);
        Task blockedYesterday = createTask("Blocked yesterday", TaskStatus.BLOCKED);
        blockedYesterday.setPlannedDate(yesterday);
        tasks.save(blockedYesterday);
        assertThat(taskService.forBoard(yesterday)).anyMatch(task -> task.getId().equals(blockedYesterday.getId()));
        assertThat(taskService.forBoard(today)).noneMatch(task -> task.getId().equals(blockedYesterday.getId()));

        Task blockedToday = createTask("Blocked today after carrying over", TaskStatus.IN_PROGRESS);
        blockedToday.setPlannedDate(yesterday);
        tasks.save(blockedToday);
        taskService.changeStatus(blockedToday.getId(), TaskStatus.BLOCKED, null);
        assertThat(taskService.forBoard(today)).filteredOn(task -> task.getId().equals(blockedToday.getId()))
                .singleElement().satisfies(task -> assertThat(task.getStatus()).isEqualTo(TaskStatus.BLOCKED));
    }

    @Test
    void boardCarriesOverIncompleteTasksFromPastDatesToToday() throws Exception {
        if (!hasBoard()) return;
        LocalDate yesterday = LocalDate.now().minusDays(1);

        // 1. Task left pending yesterday
        Task pendingFromYesterday = new Task();
        pendingFromYesterday.setName("Unfinished work from yesterday");
        pendingFromYesterday.setDescription("Should automatically roll over to today");
        pendingFromYesterday.setCategory(category);
        pendingFromYesterday.setPlannedDate(yesterday);
        pendingFromYesterday.setPriority(Priority.HIGH);
        pendingFromYesterday.setStatus(TaskStatus.IN_PROGRESS);
        pendingFromYesterday = tasks.save(pendingFromYesterday);

        // 2. Task completed yesterday (should stay on yesterday, NOT roll over)
        Task completedYesterday = new Task();
        completedYesterday.setName("Finished work yesterday");
        completedYesterday.setDescription("Should not roll over");
        completedYesterday.setCategory(category);
        completedYesterday.setPlannedDate(yesterday);
        completedYesterday.setPriority(Priority.LOW);
        completedYesterday.setStatus(TaskStatus.COMPLETED);
        completedYesterday.setCompletedAt(yesterday.atTime(17, 0));
        tasks.save(completedYesterday);

        // 3. Task planned for today
        Task todayTask = createTask("Today regular work", TaskStatus.YET_TO_START);

        // 4. View Today's Board: pending task rolls over with "Rolled over" pill
        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Unfinished work from yesterday")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Rolled over")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Today regular work")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Finished work yesterday"))));

        // 5. View Yesterday's Board: historical view contains both tasks planned for yesterday, no rollover pill
        mvc.perform(get("/board").param("date", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Unfinished work from yesterday")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Finished work yesterday")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("rolled-over-pill"))));

        Task carried = createTask("Still pending from two days ago", TaskStatus.YET_TO_START);
        carried.setPlannedDate(yesterday.minusDays(1));
        tasks.save(carried);
        mvc.perform(get("/board").param("date", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "<strong>" + LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern(
                                "d MMMM yyyy", java.util.Locale.ENGLISH)) + "</strong></div>")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "value=\"" + yesterday + "\" aria-label=\"Board date\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(carried.getName())))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("rolled-over-pill")));
        mvc.perform(get("/dashboard").param("date", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(carried.getName())));

        // 6. Complete the rolled-over task today: should stay on Today's board as completed today
        mvc.perform(post("/board/tasks/{id}/move", pendingFromYesterday.getId())
                        .param("status", "COMPLETED"))
                .andExpect(status().isOk());

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Unfinished work from yesterday")));
    }

    @Test
    void duplicateTaskStartsASeparatePendingIteration() throws Exception {
        Task source = createTask("Monthly review", TaskStatus.COMPLETED);
        source.setCompletionNote("Reviewed");
        source.setIteration(3);
        source = tasks.save(source);

        MvcResult result = mvc.perform(post("/tasks/{id}/duplicate", source.getId()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/tasks/*"))
                .andReturn();

        Task copy = tasks.findAll().stream().filter(task -> task.getName().equals("Monthly review (copy)"))
                .findFirst().orElseThrow();
        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/tasks/" + copy.getId());
        assertThat(copy.getId()).isNotEqualTo(source.getId());
        assertThat(copy.getCategory().getId()).isEqualTo(source.getCategory().getId());
        assertThat(copy.getDescription()).isEqualTo(source.getDescription());
        assertThat(copy.getPriority()).isEqualTo(source.getPriority());
        assertThat(copy.getPlannedDate()).isEqualTo(source.getPlannedDate());
        assertThat(copy.getDeadline()).isEqualTo(source.getDeadline());
        assertThat(copy.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
        assertThat(copy.getIteration()).isEqualTo(1);
        assertThat(copy.getCompletedAt()).isNull();
        assertThat(copy.getCompletionNote()).isNull();
    }

    @Test
    void exportTaskQuotesMultilineCellsAndGuardsFormulas() throws Exception {
        Task task = createTask("Expense, monthly", TaskStatus.YET_TO_START);
        task.setDescription(" =SUM(1,2)\nLine with \"quotes\"");
        tasks.save(task);

        mvc.perform(get("/tasks/{id}/export", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"task-" + task.getId() + ".csv\""))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "\"Expense, monthly\",\"' =SUM(1,2)\nLine with \"\"quotes\"\"\"")));
    }

    @Test
    void completeTaskAllowsAnyFileTypeAndMultipleFilesAndMultipleLinks() throws Exception {
        Task task = createTask("Task with unrestricted completion files", TaskStatus.IN_PROGRESS);

        MockMultipartFile zipFile = new MockMultipartFile("files", "bundle.zip", "application/zip", "zip-contents".getBytes());
        MockMultipartFile binFile = new MockMultipartFile("files", "firmware.bin", "application/octet-stream", "binary-data".getBytes());
        MockMultipartFile csvFile = new MockMultipartFile("files", "metrics.csv", "text/csv", "col1,col2\n1,2".getBytes());

        mvc.perform(multipart("/tasks/{id}/status", task.getId())
                        .file(zipFile)
                        .file(binFile)
                        .file(csvFile)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Delivered zip archive, firmware, and metric reports.")
                        .param("linkUrls", "https://github.com/project/pull/42")
                        .param("linkLabels", "GitHub PR")
                        .param("linkUrls", "https://docs.google.com/spec")
                        .param("linkLabels", "Architecture Spec"))
                .andExpect(status().is3xxRedirection());

        Task updated = tasks.findById(task.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(updated.getCompletionNote()).isEqualTo("Delivered zip archive, firmware, and metric reports.");

        var savedFiles = attachments.findByTaskIdOrderByCreatedAtDesc(task.getId());
        assertThat(savedFiles).hasSize(3);
        assertThat(savedFiles).extracting("originalName").containsExactlyInAnyOrder("bundle.zip", "firmware.bin", "metrics.csv");

        var savedLinks = links.findByTaskIdOrderByCreatedAtDesc(task.getId());
        assertThat(savedLinks).hasSize(2);
        assertThat(savedLinks).extracting("url").containsExactlyInAnyOrder("https://github.com/project/pull/42", "https://docs.google.com/spec");
        assertThat(savedLinks).extracting("label").containsExactlyInAnyOrder("GitHub PR", "Architecture Spec");
    }

    @Test
    void taskAttachmentsAcceptDiskImagesAndArchives() throws Exception {
        Task task = createTask("Task attachment format check", TaskStatus.IN_PROGRESS);
        byte[] diskImage = {1, 2, 3};
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId())
                        .file(new MockMultipartFile("files", "installer.dmg", "application/x-apple-diskimage", diskImage))
                        .file(new MockMultipartFile("files", "bundle.zip", "application/zip", "zip-contents".getBytes())))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("success"));

        var savedFiles = attachments.findByTaskIdOrderByCreatedAtDesc(task.getId());
        assertThat(savedFiles).extracting("originalName").containsExactlyInAnyOrder("installer.dmg", "bundle.zip");
        var dmg = savedFiles.stream().filter(file -> file.getOriginalName().endsWith(".dmg")).findFirst().orElseThrow();
        mvc.perform(get("/tasks/{id}/attachments/{fileId}", task.getId(), dmg.getId()).param("preview", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andExpect(content().bytes(diskImage));
    }

    @Test
    void latestUpdateAndTimelineUseIndividualSessionDates() throws Exception {
        Task task = createTask("Task for latest update test", TaskStatus.IN_PROGRESS);
        String url = "/tasks/{id}/progress/latest";
        mvc.perform(get(url, task.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recordedAt").doesNotExist());

        LocalDateTime statusDate = LocalDateTime.now().minusHours(2).withSecond(0).withNano(0);
        activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(), category.getName(),
                category.getColor(), TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                TaskStatus.YET_TO_START, statusDate, null));
        mvc.perform(get(url, task.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recordedAt").value(statusDate.toString()));

        LocalDateTime progressDate = statusDate.plusHours(1);
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("description", "Reviewed the work in progress.")
                        .param("recordedAt", progressDate.toString()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get(url, task.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recordedAt").value(progressDate.toString()));

        timeLogs.save(new TaskTimeLog(task, progressDate.minusMinutes(30), progressDate.minusMinutes(20), 600, null));
        timeLogs.save(new TaskTimeLog(task, progressDate.plusMinutes(5), progressDate.plusMinutes(15), 600, null));
        LocalDateTime latestSessionEnd = progressDate.plusMinutes(30);
        var latestSession = timeLogs.save(new TaskTimeLog(task, progressDate.plusMinutes(20), latestSessionEnd, 600, null));

        mvc.perform(get(url, task.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recordedAt").value(latestSessionEnd.toString()));

        var detail = mvc.perform(get("/tasks/{id}", task.getId())).andExpect(status().isOk()).andReturn();
        var timeline = org.jsoup.Jsoup.parse(detail.getResponse().getContentAsString()).selectFirst(".task-detail-timeline");
        assertThat(timeline.select(".timeline-work-sessions .timeline-work-list")).hasSize(2);
        assertThat(timeline.select(".timeline-work-list > li").first().id())
                .isEqualTo("work-session-" + latestSession.getId());
    }

    @Test
    void milestoneEditAcceptsAttachmentsAndLinksWithoutANote() throws Exception {
        Task task = createTask("Timeline files and links", TaskStatus.IN_PROGRESS);
        long id = task.getId();
        long eventId = activity.save(new TaskActivity(id, task.getName(), category.getId(), category.getName(),
                category.getColor(), TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                TaskStatus.YET_TO_START, LocalDateTime.now().minusMinutes(1), null)).getId();
        byte[] contents = "Attachment contents\n".repeat(4000).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mvc.perform(multipart("/tasks/{id}/progress/activity/{eventId}/edit", id, eventId)
                        .file(new MockMultipartFile("files", "review.txt", "text/plain", contents))
                        .content(contents)
                        .param("description", "")
                        .param("linkUrls", "https://example.com/review")
                        .param("linkLabels", "Review notes")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        long progressId = activity.findById(eventId).orElseThrow().getProgressUpdateId();
        assertThat(updates.findById(progressId).orElseThrow().getDescription()).isEmpty();
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(progressId))
                .extracting("originalName").containsExactly("review.txt");
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(id)).extracting("label").containsExactly("Review notes");

        mvc.perform(multipart("/tasks/{id}/progress/activity/{eventId}/edit", id, eventId)
                        .param("description", "Reviewed the timeline.")
                        .param("linkUrls", "https://example.com/follow-up")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk());
        String page = mvc.perform(get("/tasks/{id}", id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var card = org.jsoup.Jsoup.parse(page).selectFirst("[data-progress-id='" + progressId + "']");
        assertThat(card.selectFirst(".timeline-note-box").text()).isEqualTo("Reviewed the timeline.");
        assertThat(card.selectFirst(".timeline-note-box").hasAttr("contenteditable")).isFalse();
        assertThat(card.selectFirst("button.timeline-edit-hint").text()).isEqualTo("Edit");
        assertThat(card.text()).contains("review.txt", "Review notes");
        assertThat(card.select("a[href='https://example.com/follow-up']")).hasSize(1);
    }

    @Test
    void addProgressUpdateAllowsDetailsFilesAndLinks() throws Exception {
        Task task = createTask("Task for progress update test", TaskStatus.IN_PROGRESS);
        String reminder = "Review findings on Monday.\nShare the benchmark results.";

        MockMultipartFile zipFile = new MockMultipartFile("files", "work-in-progress.zip", "application/zip", "zip-bytes".getBytes());
        MockMultipartFile logFile = new MockMultipartFile("files", "output.log", "text/plain", "log data".getBytes());

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(zipFile)
                        .file(logFile)
                        .param("description", "Completed initial architecture draft and benchmarks.")
                        .param("reminder", reminder)
                        .param("linkUrls", "https://github.com/project/commit/abc1234")
                        .param("linkLabels", "Draft Commit")
                        .param("linkUrls", "https://docs.google.com/benchmark-results")
                        .param("linkLabels", "Benchmark Results"))
                .andExpect(status().is3xxRedirection());

        Task updated = tasks.findById(task.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);

        // 2. Progress update was saved with description and reminder
        var progressList = updates.findByTaskIdOrderByRecordedAtDesc(task.getId());
        assertThat(progressList).hasSize(1);
        ProgressUpdate savedProgress = progressList.get(0);
        assertThat(savedProgress.getDescription()).isEqualTo("Completed initial architecture draft and benchmarks.");
        assertThat(savedProgress.getReminder()).isEqualTo(reminder);

        // 3. Files were attached to the progress update (progressUpdateId set)
        var attachedFiles = attachments.findByProgressUpdateIdOrderByCreatedAtDesc(savedProgress.getId());
        assertThat(attachedFiles).hasSize(2);
        assertThat(attachedFiles).extracting("originalName").containsExactlyInAnyOrder("work-in-progress.zip", "output.log");
        assertThat(attachedFiles).extracting("progressUpdateId").containsOnly(savedProgress.getId());

        // 4. Reference links were saved
        var taskLinks = links.findByTaskIdOrderByCreatedAtDesc(task.getId());
        assertThat(taskLinks).hasSize(2);
        assertThat(taskLinks).extracting("url").containsExactlyInAnyOrder(
                "https://github.com/project/commit/abc1234",
                "https://docs.google.com/benchmark-results"
        );
        assertThat(taskLinks).extracting("label").containsExactlyInAnyOrder("Draft Commit", "Benchmark Results");
        assertThat(taskLinks).extracting("progressUpdateId").containsOnly(savedProgress.getId());
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "data-detail-progress-trigger", "data-timeline-card", "Attachments · 2",
                        "Links · 2", "timelineEntryModal", "progressUpdateModal")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("progress-upload"))));

        var replacedFile = attachedFiles.get(0);
        var removedFile = attachedFiles.get(1);
        var editedLink = taskLinks.get(0);
        var removedLink = taskLinks.get(1);
        mvc.perform(multipart("/tasks/{taskId}/progress/{progressId}/edit", task.getId(), savedProgress.getId())
                        .file(new MockMultipartFile("replaceFile." + replacedFile.getId(), "replacement.txt", "text/plain", "Replacement".getBytes()))
                        .file(new MockMultipartFile("files", "new.txt", "text/plain", "New attachment".getBytes()))
                        .param("removeFile." + removedFile.getId(), "on")
                        .param("existingLinkUrl." + editedLink.getId(), "https://example.com/updated")
                        .param("existingLinkLabel." + editedLink.getId(), "Updated reference")
                        .param("removeLink." + removedLink.getId(), "on")
                        .param("linkUrls", "https://example.org/new")
                        .param("linkLabels", "New reference")
                        .param("description", "Revised architecture notes.")
                        .param("reminder", ""))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        ProgressUpdate edited = updates.findById(savedProgress.getId()).orElseThrow();
        assertThat(edited.getDescription()).isEqualTo("Revised architecture notes.");
        assertThat(edited.getReminder()).isNull();
        assertThat(edited.getIteration()).isEqualTo(savedProgress.getIteration());
        assertThat(edited.getRecordedAt()).isEqualTo(savedProgress.getRecordedAt());
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(edited.getId()))
                .extracting("originalName").containsExactlyInAnyOrder("replacement.txt", "new.txt");
        assertThat(links.findById(editedLink.getId()).orElseThrow().getUrl()).isEqualTo("https://example.com/updated");
        assertThat(links.findById(removedLink.getId())).isEmpty();
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(task.getId()))
                .extracting("label").containsExactlyInAnyOrder("Updated reference", "New reference");

    }

    @Test
    void boardRendersProgressActionButtonAndCountBadge() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Task on board with progress", TaskStatus.IN_PROGRESS);

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("btn-action-progress")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("open-progress-modal-btn")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("progressUpdateModal")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("btn-action-blue"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("btn-action-green"))));
    }

    @Test
    void boardStatusMoveReopensCompletedTaskWithoutAddingProgress() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Completed task that needs rework", TaskStatus.COMPLETED);
        task.setCompletionNote("First iteration delivered");
        tasks.save(task);

        Task anchor = createTask("Existing in-progress card", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/board/tasks/{id}/move", task.getId())
                        .param("before", anchor.getId().toString())
                        .param("status", "IN_PROGRESS").param("date", task.getPlannedDate().toString())
                        .param("completionTransition", "REOPEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("YET_TO_START"));

        Task reworked = tasks.findById(task.getId()).orElseThrow();
        assertThat(reworked.getIteration()).isEqualTo(2);
        assertThat(reworked.getCompletedAt()).isNull();
        assertThat(reworked.getCompletionNote()).isNull();
        assertThat(reworked.getPlannedDate()).isEqualTo(task.getPlannedDate());
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();

        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Iteration 2 created")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("First iteration delivered"))));
        mvc.perform(get("/tasks/{id}", task.getId()).param("iteration", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("First iteration delivered")));

        var board = mvc.perform(get("/board").param("date", task.getPlannedDate().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var card = org.jsoup.Jsoup.parse(board).selectFirst(
                ".kanban-column[data-status=YET_TO_START] .task-card[data-task-id=" + task.getId() + "]");
        assertThat(card).isNotNull();
        assertThat(card.select(".task-card-title [data-board-iteration]").eachText()).containsExactly("Iteration 2");
    }

    @Test
    void reworkTimelineOmitsInferredStartUntilExplicitTransition() throws Exception {
        Task task = createTask("Rework with inferred start", TaskStatus.YET_TO_START);
        taskService.updateStatus(task.getId(), TaskStatus.COMPLETED, null);
        LocalDateTime startedAt = LocalDateTime.now().withNano(0).plusDays(1);
        taskService.updateStatus(task.getId(), TaskStatus.IN_PROGRESS, null, startedAt);
        activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(),
                category.getName(), category.getColor(), TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                null, startedAt.plusMinutes(1), "Started work on " + task.getName() + "."));

        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.YET_TO_START);
        String page = mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(org.jsoup.Jsoup.parse(page).select("ol.task-detail-timeline").first()
                .select("[data-timeline-status]").eachAttr("data-timeline-status"))
                .containsExactly("YET_TO_START");
    }

    @Test
    void iterationTimelineShowsYetToStartWhenReopenActivityIsMissing() throws Exception {
        Task task = createTask("Reopened task with incomplete activity history", TaskStatus.IN_PROGRESS);
        taskService.updateStatus(task.getId(), TaskStatus.COMPLETED, null);
        var startedAt = tasks.findById(task.getId()).orElseThrow().getCompletedAt().plusDays(1);
        taskService.updateStatus(task.getId(), TaskStatus.YET_TO_START, null, startedAt);
        taskService.updateStatus(task.getId(), TaskStatus.IN_PROGRESS, null, startedAt.plusHours(1));
        activity.deleteAll(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()).stream()
                .filter(event -> event.getStatus() == TaskStatus.YET_TO_START).toList());

        var page = mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var currentTimeline = org.jsoup.Jsoup.parse(page).selectFirst("ol.task-detail-timeline");
        assertThat(currentTimeline.select("[data-timeline-status]").eachAttr("data-timeline-status"))
                .containsExactly("IN_PROGRESS", "YET_TO_START");
        assertThat(currentTimeline.selectFirst("[data-timeline-status=YET_TO_START]").text())
                .contains("Iteration 2 created", "Yet to start");
    }

    @Test
    void boardRollsBackToLatestMatchingStateWhileKeepingProgressAndAttachments() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Correct a premature completion", TaskStatus.IN_PROGRESS);
        String date = task.getPlannedDate().toString();
        String move = "/board/tasks/{id}/move";

        mvc.perform(post(move, task.getId()).param("status", "COMPLETED").param("completionNote", "First delivery"))
                .andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "IN_PROGRESS").param("date", date)
                        .param("completionTransition", "REOPEN"))
                .andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "IN_PROGRESS")).andExpect(status().isOk());
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(new MockMultipartFile("files", "notes.txt", "text/plain", "sample".getBytes()))
                        .param("description", "Second iteration progress"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post(move, task.getId()).param("status", "BLOCKED")).andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "IN_PROGRESS")).andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "BLOCKED")).andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "COMPLETED").param("completionNote", "Premature delivery"))
                .andExpect(status().isOk());

        mvc.perform(get("/board").param("date", date))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "progressUpdateModal", "boardStatusOptions", "Start a new iteration", "Move back")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("boardReverseMoveModal"))));

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "IN_PROGRESS").param("expectedStatus", "COMPLETED").param("date", date)
                        .param("completionTransition", "REMOVE_COMPLETION")
                        .param("description", "Restored task for follow-up")
                        .param("linkUrls", "https://example.com/follow-up")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.description").value("Restored task for follow-up"));

        assertThat(tasks.findById(task.getId())).hasValueSatisfying(saved -> {
            assertThat(saved.getIteration()).isEqualTo(2);
            assertThat(saved.getCompletedAt()).isNull();
            assertThat(saved.getCompletionNote()).isNull();
        });
        assertThat(iterations.findByTaskIdAndIterationNumber(task.getId(), 2)).hasValueSatisfying(current -> {
            assertThat(current.getCompletedAt()).isNull();
            assertThat(current.getCompletionNote()).isNull();
        });
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.COMPLETED)
                .extracting(TaskActivity::getNote).containsExactly("First delivery");
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED)
                .extracting(TaskActivity::getStatus)
                .containsExactly(TaskStatus.IN_PROGRESS, TaskStatus.BLOCKED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START);
        var progress = updates.findByTaskIdOrderByRecordedAtDesc(task.getId());
        assertThat(progress).extracting(ProgressUpdate::getDescription)
                .containsExactly("Restored task for follow-up", "Second iteration progress");
        assertThat(progress.get(0).getIteration()).isEqualTo(2);
        assertThat(links.findByProgressUpdateIdOrderByCreatedAtDesc(progress.get(0).getId()))
                .singleElement().satisfies(link -> assertThat(link.getUrl()).isEqualTo("https://example.com/follow-up"));
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(progress.get(1).getId()))
                .extracting(Attachment::getOriginalName).containsExactly("notes.txt");

        mvc.perform(post(move, task.getId()).param("status", "BLOCKED").param("date", date)
                        .param("completionTransition", "REMOVE_COMPLETION"))
                .andExpect(status().isBadRequest());
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void rememberMigrationPreservesLegacyReminderTextAndOrder() {
        var database = new org.springframework.jdbc.datasource.SingleConnectionDataSource(
                "jdbc:h2:mem:remember-migration;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE", "sa", "", true);
        try {
            var legacy = new JdbcTemplate(database);
            String root = "db/migration/";
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.ClassPathResource(root + "V1__initial_schema.sql")).execute(database);
            legacy.update("""
                    insert into categories(id, name, color, created_at, updated_at)
                    values (1, 'Development', '#000000', current_timestamp, current_timestamp)
                    """);
            legacy.update("""
                    insert into tasks(id, name, status, priority, category_id, planned_date, created_at, updated_at)
                    values (1, 'Deploy application', 'IN_PROGRESS', 'MEDIUM', 1, current_date, current_timestamp, current_timestamp)
                    """);
            legacy.update("""
                    insert into progress_updates(id, task_id, description, reminder, recorded_at, created_at, updated_at)
                    values (1, 1, '', 'Check build', timestamp '2026-01-02 12:00:00', current_timestamp, current_timestamp),
                           (2, 1, '', 'Read release notes', timestamp '2026-01-01 12:00:00', current_timestamp, current_timestamp),
                           (3, 1, '', '  ', current_timestamp, current_timestamp, current_timestamp)
                    """);

            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.ClassPathResource(root + "V49__remember.sql")).execute(database);

            assertThat(legacy.queryForObject("select source_task_id from remember_items", Long.class)).isEqualTo(1L);
            assertThat(legacy.queryForList("select body from remember_blocks order by sort_order", String.class))
                    .containsExactly("Read release notes", "Check build");
        } finally {
            database.destroy();
        }
    }

    @Test
    void rememberReplacesTaskReminderEditorAndSavesNestedBlocks() throws Exception {
        Task task = createTask("Remember source task", TaskStatus.IN_PROGRESS);
        String taskPage = mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(taskPage).contains("href=\"/remember\"").doesNotContain("Things to remember");

        mvc.perform(get("/remember")).andExpect(status().isOk()).andExpect(view().name("remember"));
        mvc.perform(post("/remember/collections").contentType("application/json").content("""
                {"name":"Development"}
                """)).andExpect(status().isNoContent());

        String id = java.util.UUID.randomUUID().toString();
        String procedure = java.util.UUID.randomUUID().toString();
        String step = java.util.UUID.randomUUID().toString();
        String text = java.util.UUID.randomUUID().toString();
        String item = """
                {"id":"%s","revision":-1,"title":"Deployment","description":"","tags":"production",
                 "state":"active","pinned":true,"collection":"Development","blocks":[
                  {"id":"%s","type":"procedure","title":"Deploy","body":""},
                  {"id":"%s","parentId":"%s","type":"step","title":"Check build","body":""},
                  {"id":"%s","parentId":"%s","type":"text","title":"","body":"Read the release notes"}
                 ]}
                """.formatted(id, procedure, step, procedure, text, step);

        mvc.perform(post("/remember/items").contentType("application/json").content(item))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(0));
        mvc.perform(post("/remember/items").contentType("application/json").content(item))
                .andExpect(status().isConflict());
        String update = item.replace("\"revision\":-1", "\"revision\":0").replace("release notes", "build output");
        mvc.perform(post("/remember/items").contentType("application/json").content(update))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(post("/remember/items").contentType("application/json")
                        .content(update.replace("\"revision\":0", "\"revision\":1").replace("\"text\"", "\"password\"")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/remember/items")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].blocks[2].parentId").value(step))
                .andExpect(jsonPath("$.items[0].blocks[2].body").value("Read the build output"));

        mvc.perform(get("/remember/items").param("summary", "true").param("itemId", id))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].blocks[2].body").value(""));
        mvc.perform(get("/remember/items").param("summary", "true").param("term", "build output"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].blocks[2].body").value("Read the build output"));

        var started = mvc.perform(post("/remember/runs/start").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("itemId", id, "procedureId", procedure))))
                .andExpect(status().isOk()).andReturn();
        String run = objectMapper.readTree(started.getResponse().getContentAsString()).get("id").asText();
        mvc.perform(post("/remember/runs").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", run, "revision", 0, "notes", "Build passed", "completedSteps", 1))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(post("/remember/items").contentType("application/json")
                        .content(update.replace("\"revision\":0", "\"revision\":1").replace("build output", "deployment log")))
                .andExpect(status().isOk());
        mvc.perform(get("/remember/runs").param("itemId", id).param("procedureId", procedure))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].finishedAt").isNotEmpty())
                .andExpect(jsonPath("$[0].notes").value("Build passed"))
                .andExpect(jsonPath("$[0].snapshot.blocks[1].body").value("Read the build output"));
    }

    @Test
    void rememberEmptyTrashDeletesOnlyConfirmedUnchangedItems() throws Exception {
        var visible = java.util.UUID.randomUUID();
        var concurrent = java.util.UUID.randomUUID();
        jdbc.update("insert into remember_items(id, title, state) values (?, ?, 'trash'), (?, ?, 'trash')",
                visible, "Reviewed", concurrent, "Added in another window");
        var stale = List.of(Map.of("id", visible, "revision", 0), Map.of("id", concurrent, "revision", 1));
        mvc.perform(post("/remember/trash/empty").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("items", stale))))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from remember_items where id = ?", Integer.class, visible))
                .isEqualTo(1);
        mvc.perform(post("/remember/trash/empty").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("items", List.of(Map.of("id", visible, "revision", 0))))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(1));
        assertThat(jdbc.queryForObject("select count(*) from remember_items where id = ?", Integer.class, concurrent))
                .isEqualTo(1);
        jdbc.update("delete from remember_items where id = ?", concurrent);
    }

    @Test
    void rememberAcceptsValidItemsLargerThanThePreviousRequestLimit() throws Exception {
        var blocks = java.util.stream.IntStream.range(0, 200)
                .mapToObj(index -> Map.of("id", java.util.UUID.randomUUID(), "type", "text",
                        "title", "Block " + index, "body", "x".repeat(12000))).toList();
        var id = java.util.UUID.randomUUID();
        mvc.perform(post("/remember/items").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("id", id, "revision", -1,
                                "title", "Large item", "state", "active", "blocks", blocks))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from remember_blocks where item_id = ?", Integer.class, id))
                .isEqualTo(200);
        jdbc.update("delete from remember_items where id = ?", id);
    }

    @Test
    void rememberSchedulesDatesAndEnforcesProcedurePrerequisites() throws Exception {
        Task task = createTask("Deployment focus", TaskStatus.IN_PROGRESS);
        var id = java.util.UUID.randomUUID();
        var procedure = java.util.UUID.randomUUID();
        var optional = java.util.UUID.randomUUID();
        var dependent = java.util.UUID.randomUUID();
        var date = java.util.UUID.randomUUID();
        var blocks = List.of(
                Map.of("id", procedure, "type", "procedure", "title", "Deploy", "body", ""),
                Map.of("id", optional, "parentId", procedure, "type", "step", "title", "Verify",
                        "body", "", "optionalStep", true),
                Map.of("id", dependent, "parentId", procedure, "type", "step", "title", "Release",
                        "body", "", "requiredStepId", optional),
                Map.of("id", date, "type", "date", "title", "Release date", "body", "2026-01-01",
                        "remindAt", java.time.Instant.now().minusSeconds(60).toString()));
        mvc.perform(post("/remember/items").contentType("application/json").content(objectMapper.writeValueAsString(
                        Map.of("id", id, "revision", -1, "title", "Deployment", "state", "active",
                                "sourceTaskId", task.getId(), "blocks", blocks))))
                .andExpect(status().isOk());
        mvc.perform(get("/remember/items").param("itemId", id.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].sourceTaskId").value(task.getId().intValue()));
        mvc.perform(get("/remember/reminders/due")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].blockId").value(date.toString()))
                .andExpect(jsonPath("$[0].title").doesNotExist());
        var started = mvc.perform(post("/remember/runs/start").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of("itemId", id, "procedureId", procedure))))
                .andExpect(status().isOk()).andReturn();
        String run = objectMapper.readTree(started.getResponse().getContentAsString()).get("id").asText();
        mvc.perform(post("/remember/runs").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", run, "revision", 0, "completedSteps", 1, "skip", true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.skippedSteps[0]").value(optional.toString()));
        mvc.perform(post("/remember/runs").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", run, "revision", 1, "completedSteps", 2))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/remember/runs").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", run, "revision", 1, "completedSteps", 0))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.skippedSteps").isEmpty());
        mvc.perform(post("/remember/runs").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", run, "revision", 2, "completedSteps", 1))))
                .andExpect(status().isOk());
        mvc.perform(post("/remember/runs").contentType("application/json")
                        .content(objectMapper.writeValueAsString(Map.of(
                                "id", run, "revision", 3, "completedSteps", 2))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.finishedAt").isNotEmpty());
        jdbc.update("delete from remember_items where id = ?", id);
    }

    @Test
    void rememberSearchPreviewMatchesItemsBlocksAndAttachmentsAndExcludesTrash() throws Exception {
        java.util.UUID activeId = java.util.UUID.randomUUID();
        java.util.UUID blockId = java.util.UUID.randomUUID();
        java.util.UUID archivedId = java.util.UUID.randomUUID();
        java.util.UUID trashedId = java.util.UUID.randomUUID();
        java.util.UUID attachmentId = java.util.UUID.randomUUID();
        try {
            jdbc.update("insert into remember_collections(name) values ('SearchCol') on conflict do nothing");
            jdbc.update("""
                    insert into remember_items(id, title, description, collection, tags, state, pinned)
                    values (?, 'Alpha deploy guide', 'Release notes', 'SearchCol', 'ops', 'active', true)
                    """, activeId);
            jdbc.update("""
                    insert into remember_blocks(id, item_id, type, title, body, sort_order)
                    values (?, ?, 'text', 'Check', 'UniquePhrase99 in block body', 0)
                    """, blockId, activeId);
            jdbc.update("""
                    insert into remember_attachments(id, item_id, file_name, content_type, size_bytes, content)
                    values (?, ?, 'runbook-diagram.png', 'image/png', 1, ?)
                    """, attachmentId, activeId, new byte[] {1});
            jdbc.update("""
                    insert into remember_items(id, title, description, state)
                    values (?, 'Archived Alpha note', 'Old', 'archived')
                    """, archivedId);
            jdbc.update("""
                    insert into remember_items(id, title, description, state)
                    values (?, 'Trashed Alpha note', 'Hidden', 'trash')
                    """, trashedId);

            mvc.perform(get("/remember/search-preview").param("query", "alpha"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.count").value(2))
                    .andExpect(jsonPath("$.hasMore").value(false))
                    .andExpect(jsonPath("$.matches[0].name").value("Alpha deploy guide"))
                    .andExpect(jsonPath("$.matches[0].url").value("/remember#item=" + activeId))
                    .andExpect(jsonPath("$.matches[1].name").value("Archived Alpha note"))
                    .andExpect(jsonPath("$.matches[1].detail").value("Archived"));

            mvc.perform(get("/remember/search-preview").param("query", "uniquephrase99"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.count").value(1))
                    .andExpect(jsonPath("$.matches[0].url").value("/remember#item=" + activeId + "&block=" + blockId));

            mvc.perform(get("/remember/search-preview").param("query", "runbook-diagram"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.count").value(1))
                    .andExpect(jsonPath("$.matches[0].name").value("Alpha deploy guide"));

            mvc.perform(get("/remember/search-preview").param("query", "alpha").param("page", "-1"))
                    .andExpect(status().isBadRequest());
        } finally {
            jdbc.update("delete from remember_items where id in (?, ?, ?)", activeId, archivedId, trashedId);
            jdbc.update("delete from remember_collections where name = 'SearchCol'");
        }
    }

    @Test
    void editingReminderFromTimelineKeepsBlankCompletionNote() throws Exception {
        Task task = createTask("Completion with only a reminder", TaskStatus.IN_PROGRESS);
        long id = task.getId();
        mvc.perform(multipart("/tasks/{id}/progress", id)
                        .param("status", "COMPLETED").param("reminder", "Follow up"))
                .andExpect(status().is3xxRedirection());
        var update = updates.findByTaskIdOrderByRecordedAtDesc(id).get(0);
        String edit = "/tasks/{id}/progress/{progressId}/edit";

        mvc.perform(post(edit, id, update.getId())
                        .param("description", update.getDescription()).param("reminder", "Follow up tomorrow"))
                .andExpect(status().is3xxRedirection());
        assertThat(tasks.findById(id)).hasValueSatisfying(saved -> assertThat(saved.getCompletionNote()).isNullOrEmpty());

        mvc.perform(post(edit, id, update.getId()).param("description", "Finished processing the report"))
                .andExpect(status().is3xxRedirection());
        assertThat(updates.findById(update.getId())).hasValueSatisfying(saved ->
                assertThat(saved.getReminder()).isEqualTo("Follow up tomorrow"));
        assertThat(tasks.findById(id)).hasValueSatisfying(saved ->
                assertThat(saved.getCompletionNote()).isEqualTo("Finished processing the report"));
    }

    @ParameterizedTest
    @CsvSource({"IN_PROGRESS, YET_TO_START", "BLOCKED, YET_TO_START", "BLOCKED, IN_PROGRESS"})
    void boardCanRemoveLaterStatusChangesForAnUnfinishedTask(TaskStatus source, TaskStatus target) throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Restore an earlier board status", target);
        String date = task.getPlannedDate().toString();
        taskService.updateStatus(task.getId(), source, null);
        var boardHtml = mvc.perform(get("/board").param("date", date))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(org.jsoup.Jsoup.parse(boardHtml).selectFirst("[data-task-id='" + task.getId() + "'][data-rollback-statuses]")
                .attr("data-rollback-statuses").split(",")).contains(target.name());

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", target.name())
                        .param("expectedStatus", source.name())
                        .param("date", date)
                        .param("completionTransition", "REMOVE_COMPLETION")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(target.name()))
                .andExpect(jsonPath("$.iteration").value(1));

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .extracting(TaskActivity::getStatus).doesNotContain(source);
    }

    @ParameterizedTest
    @CsvSource({"IN_PROGRESS, false", "IN_PROGRESS, true", "YET_TO_START, false", "YET_TO_START, true"})
    void boardCanConfirmBackwardMoveFromBlockedColumn(TaskStatus target, boolean useDropAnchor) throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Move blocked task to " + target, TaskStatus.BLOCKED);
        String date = task.getPlannedDate().toString();
        Task anchor = createTask("Existing destination card", target);

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", target.name())
                        .param("expectedStatus", "BLOCKED")
                        .param("date", date)
                        .param("completionTransition", "REOPEN")
                        .header("Accept", "application/json"))
                .andExpect(status().isBadRequest());

        var move = multipart("/tasks/{id}/progress", task.getId())
                .file(new MockMultipartFile("files", "notes.txt", "text/plain", "sample".getBytes()))
                .param("status", target.name())
                .param("expectedStatus", "BLOCKED")
                .param("date", date)
                .param("description", "Dependency resolved")
                .param("reminder", "Check with the team")
                .param("recordedAt", date + "T09:30")
                .header("Accept", "application/json");
        // Dropdown appends to the column. Drag and drop also sends a placement anchor.
        if (useDropAnchor) {
            move.param("before", anchor.getId().toString());
        }
        mvc.perform(move)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(target.name()));

        assertThat(tasks.findById(task.getId())).hasValueSatisfying(saved -> {
            assertThat(saved.getIteration()).isEqualTo(1);
            assertThat(saved.getBoardPosition()).isEqualTo(useDropAnchor ? 0 : 1);
        });
        var savedUpdates = updates.findByTaskIdOrderByRecordedAtDesc(task.getId());
        assertThat(savedUpdates).singleElement().satisfies(update -> {
            assertThat(update.getDescription()).isEqualTo("Dependency resolved");
            assertThat(update.getReminder()).isEqualTo("Check with the team");
            assertThat(update.getRecordedAt()).isEqualTo(LocalDateTime.parse(date + "T09:30"));
            assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                    .filteredOn(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED)
                    .singleElement().satisfies(event -> {
                        assertThat(event.getPreviousStatus()).isEqualTo(TaskStatus.BLOCKED);
                        assertThat(event.getStatus()).isEqualTo(target);
                        assertThat(event.getProgressUpdateId()).isEqualTo(update.getId());
                    });
            assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(update.getId()))
                    .extracting(Attachment::getOriginalName).containsExactly("notes.txt");
        });
        MvcResult boardResult = mvc.perform(get("/board").param("date", date))
                .andExpect(status().isOk()).andReturn();
        var board = (java.util.Map<?, ?>) boardResult.getModelAndView().getModel().get("board");
        assertThat((List<?>) board.get(target)).extracting(Task.class::cast)
                .filteredOn(card -> card.getId().equals(task.getId()))
                .singleElement().satisfies(card -> {
                    assertThat(card.getAttachmentCount()).isEqualTo(1);
                    assertThat(card.getProgressUpdateCount()).isEqualTo(1);
                });
    }

    @Test
    void boardRollbackClearsArchivedCompletionAfterTargetState() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Roll back through a previous iteration", TaskStatus.YET_TO_START);
        String date = task.getPlannedDate().toString();
        String move = "/board/tasks/{id}/move";

        mvc.perform(post(move, task.getId()).param("status", "IN_PROGRESS")).andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "COMPLETED").param("completionNote", "First delivery"))
                .andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "IN_PROGRESS").param("date", date)
                        .param("completionTransition", "REOPEN"))
                .andExpect(status().isOk());
        mvc.perform(post(move, task.getId()).param("status", "COMPLETED").param("completionNote", "Second delivery"))
                .andExpect(status().isOk());

        mvc.perform(post(move, task.getId()).param("status", "IN_PROGRESS").param("date", date)
                        .param("completionTransition", "REMOVE_COMPLETION"))
                .andExpect(status().isOk());
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .noneMatch(event -> event.getAction() == TaskActivity.Action.COMPLETED);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED)
                .extracting(TaskActivity::getStatus).containsExactly(TaskStatus.IN_PROGRESS);
        assertThat(iterations.findByTaskIdOrderByIterationNumberAsc(task.getId()))
                .hasSize(2)
                .allSatisfy(iteration -> {
                    assertThat(iteration.getCompletedAt()).isNull();
                    assertThat(iteration.getCompletionNote()).isNull();
                });
    }

    @Test
    void progressFormValidatesCompletionNoteBeforeSaving() throws Exception {
        Task task = createTask("Progress form completion limit", TaskStatus.IN_PROGRESS);
        String progressDescription = "a".repeat(3000);

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "COMPLETED")
                        .param("description", progressDescription)
                        .header("Accept", "application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Use 2,000 characters or fewer when completing a task."));

        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("description", progressDescription))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        String completionNote = "b".repeat(2000);
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "COMPLETED").param("description", completionNote))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        assertThat(tasks.findById(task.getId()).orElseThrow().getCompletionNote()).isEqualTo(completionNote);
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId()))
                .extracting(ProgressUpdate::getDescription)
                .containsExactlyInAnyOrder(progressDescription, completionNote);
    }

    @Test
    void completingWithoutDescriptionDoesNotSaveTheTimelineLabelAsACompletionNote() throws Exception {
        Task task = createTask("Complete without a note", TaskStatus.IN_PROGRESS);

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "COMPLETED").param("description", "  "))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        assertThat(tasks.findById(task.getId()).orElseThrow()).satisfies(saved -> {
            assertThat(saved.getStatus()).isEqualTo(TaskStatus.COMPLETED);
            assertThat(saved.getCompletionNote()).isNull();
        });
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId()))
                .singleElement().extracting(ProgressUpdate::getDescription).isEqualTo("Completed");
    }

    @Test
    void progressAndStatusUpdatesAllowedForAllStatuses() throws Exception {
        for (TaskStatus initialStatus : List.of(TaskStatus.YET_TO_START, TaskStatus.COMPLETED, TaskStatus.BLOCKED)) {
            Task task = createTask("Any status progress " + initialStatus, initialStatus);
            mvc.perform(get("/tasks/{id}", task.getId()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("Add progress update")));
            mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                            .param("description", "Status and progress update")
                            .param("status", "IN_PROGRESS")
                            .header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
            TaskStatus expected = initialStatus == TaskStatus.COMPLETED ? TaskStatus.YET_TO_START : TaskStatus.IN_PROGRESS;
            assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(expected);
            assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).hasSize(1);
        }

        Task active = createTask("Active progress", TaskStatus.IN_PROGRESS);
        mvc.perform(multipart("/tasks/{id}/progress", active.getId())
                        .param("status", "COMPLETED").param("description", "Final progress")
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(active.getId()))
                .singleElement().extracting(ProgressUpdate::getDescription).isEqualTo("Final progress");
    }

    @Test
    void multipleFileUploadsAllowedInAllPlaces() throws Exception {
        // 1. Task Creation with multiple files
        MockMultipartFile f1 = new MockMultipartFile("attachments", "file1.pdf", "application/pdf", "pdf1".getBytes());
        MockMultipartFile f2 = new MockMultipartFile("attachments", "file2.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "word2".getBytes());
        MockMultipartFile f3 = new MockMultipartFile("attachments", "file3.png", "image/png", "png3".getBytes());

        mvc.perform(multipart("/tasks/save")
                        .file(f1).file(f2).file(f3)
                        .param("name", "Task with multiple files")
                        .param("linkUrls", "https://example.com/spec?q=one,two", "", "https://example.org/notes")
                        .param("linkLabels", "Project spec", "", "Meeting notes")
                        .param("categoryId", category.getId().toString())
                        .param("plannedDate", LocalDate.now().toString())
                        .param("priority", "HIGH")
                        .param("status", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection());

        Task created = tasks.findAll().stream()
                .filter(t -> "Task with multiple files".equals(t.getName()))
                .findFirst().orElseThrow();

        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(created.getId()))
                .hasSize(3)
                .extracting("originalName")
                .containsExactlyInAnyOrder("file1.pdf", "file2.docx", "file3.png");

        assertThat(links.findByTaskIdOrderByCreatedAtDesc(created.getId()))
                .extracting("url").containsExactlyInAnyOrder("https://example.com/spec?q=one,two", "https://example.org/notes");
        mvc.perform(get("/tasks/{id}/edit", created.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "task-editor-files-heading", "file1.pdf", "task-editor-links-heading")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Project spec")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Meeting notes")));

        // 2. Direct upload of multiple files to task
        MockMultipartFile direct1 = new MockMultipartFile("files", "direct1.txt", "text/plain", "data1".getBytes());
        MockMultipartFile direct2 = new MockMultipartFile("files", "direct2.pdf", "application/pdf", "data2".getBytes());

        mvc.perform(multipart("/tasks/{id}/attachments", created.getId())
                        .file(direct1).file(direct2))
                .andExpect(status().is3xxRedirection());

        var foundAttachments = attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(created.getId());
        assertThat(foundAttachments).hasSize(5);

        // 3. Adding progress update with multiple files
        MockMultipartFile prog1 = new MockMultipartFile("files", "prog1.log", "text/plain", "log1".getBytes());
        MockMultipartFile prog2 = new MockMultipartFile("files", "prog2.zip", "application/zip", "zip2".getBytes());

        mvc.perform(multipart("/tasks/{id}/progress", created.getId())
                        .file(prog1).file(prog2)
                        .param("description", "Progress with 2 files")
                        .param("status", "IN_PROGRESS")
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        var updateList = updates.findByTaskIdOrderByRecordedAtDesc(created.getId());
        assertThat(updateList).hasSize(1);
        var progressUpdate = updateList.get(0);
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(progressUpdate.getId()))
                .hasSize(2)
                .extracting("originalName")
                .containsExactlyInAnyOrder("prog1.log", "prog2.zip");

        // 4. Direct upload of multiple files to existing progress update
        MockMultipartFile inlineProg1 = new MockMultipartFile("files", "extra1.jpg", "image/jpeg", "jpg1".getBytes());
        MockMultipartFile inlineProg2 = new MockMultipartFile("files", "extra2.json", "application/json", "json2".getBytes());

        mvc.perform(multipart("/tasks/{taskId}/progress/{progressId}/attachments", created.getId(), progressUpdate.getId())
                        .file(inlineProg1).file(inlineProg2))
                .andExpect(status().is3xxRedirection());

        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(progressUpdate.getId()))
                .hasSize(4);

        // 5. Completing task with multiple completion files
        MockMultipartFile comp1 = new MockMultipartFile("files", "final-report.pdf", "application/pdf", "final".getBytes());
        MockMultipartFile comp2 = new MockMultipartFile("files", "delivery.tar", "application/x-tar", "tar".getBytes());

        mvc.perform(multipart("/tasks/{id}/status", created.getId())
                        .file(comp1).file(comp2)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Finished all requirements"))
                .andExpect(status().is3xxRedirection());

        Task finished = tasks.findById(created.getId()).orElseThrow();
        assertThat(finished.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(created.getId()))
                .hasSize(7)
                .extracting("originalName")
                .contains("final-report.pdf", "delivery.tar");
    }

    @Test
    void editTaskPreviewsAndRemovesSavedMaterials() throws Exception {
        Task task = createTask("Task with saved materials", TaskStatus.YET_TO_START);
        mvc.perform(multipart("/tasks/{id}/attachments", task.getId())
                        .file(new MockMultipartFile("files", "report.pdf", "application/pdf", "report".getBytes())))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/links", task.getId())
                        .param("label", "Reference").param("url", "https://example.com"))
                .andExpect(status().is3xxRedirection());

        var file = attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(task.getId()).get(0);
        var link = links.findByTaskIdOrderByCreatedAtDesc(task.getId()).get(0);
        mvc.perform(get("/tasks/{id}/attachments/{fileId}", task.getId(), file.getId()).param("preview", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline")));

        mvc.perform(post("/tasks/save")
                        .param("id", task.getId().toString())
                        .param("name", task.getName())
                        .param("plannedDate", task.getPlannedDate().toString())
                        .param("categoryId", category.getId().toString())
                        .param("removeFileIds", file.getId().toString())
                        .param("removeLinkIds", link.getId().toString()))
                .andExpect(status().is3xxRedirection());
        assertThat(attachments.findById(file.getId())).isEmpty();
        assertThat(links.findById(link.getId())).isEmpty();
    }

    @Test
    void resetAppRequiresConfirmationAndClearsWorkspace() throws Exception {
        Task task = createTask("Reset fixture", TaskStatus.IN_PROGRESS);
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(new MockMultipartFile("files", "reset.txt", "text/plain", "clear this".getBytes()))
                        .param("description", "Progress before reset")
                        .param("linkUrls", "https://example.com/reset"))
                .andExpect(status().is3xxRedirection());
        var attachment = attachments.findAll().get(0);
        var file = java.nio.file.Path.of("target/test-storage/progress-attachments", attachment.getStoredName());
        assertThat(file).exists();

        mvc.perform(get("/settings"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("resetAppModal")));
        mvc.perform(post("/settings/data/reset"))
                .andExpect(redirectedUrl("/settings"))
                .andExpect(flash().attributeExists("error"));
        assertThat(tasks.findById(task.getId())).isPresent();
        assertThat(file).exists();

        mvc.perform(post("/settings/data/reset").param("confirmed", "true"))
                .andExpect(redirectedUrl("/settings"))
                .andExpect(flash().attribute("workspaceReset", true));
        assertThat(tasks.count()).isZero();
        assertThat(categories.count()).isZero();
        assertThat(updates.count()).isZero();
        assertThat(activity.count()).isZero();
        assertThat(links.count()).isZero();
        assertThat(attachments.count()).isZero();
        assertThat(file).doesNotExist();
    }

    @Test
    void boardGroupsBlockedCardsWithCompletedAndKeepsTheirStatusWhenReordered() throws Exception {
        if (!hasBoard()) return;
        Task completed = createTask("Completed board card", TaskStatus.COMPLETED);
        Task blocked = createTask("Blocked board card", TaskStatus.BLOCKED);

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "column-completed", "Completed board card", "Blocked board card")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("column-blocked"))));

        mvc.perform(post("/board/tasks/{id}/move", blocked.getId())
                        .param("date", blocked.getPlannedDate().toString())
                        .param("status", "BLOCKED")
                        .param("before", completed.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"));
        mvc.perform(get("/board"))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "column-completed", "Blocked board card", "Completed board card")));
    }

    @Test
    void pastBlockedTaskStaysOnItsOriginalBoardAfterArchive() throws Exception {
        if (!hasBoard()) return;
        LocalDate oct12 = LocalDate.now().minusDays(2);
        Task oct12Blocked = new Task();
        oct12Blocked.setName("Oct 12 blocked task");
        oct12Blocked.setDescription("Waiting for a dependency");
        oct12Blocked.setCategory(category);
        oct12Blocked.setPlannedDate(oct12);
        oct12Blocked.setPriority(Priority.HIGH);
        oct12Blocked.setStatus(TaskStatus.BLOCKED);
        tasks.save(oct12Blocked);

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Oct 12 blocked task"))));

        taskService.archive(oct12Blocked.getId());
        mvc.perform(get("/board").param("date", oct12.toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Oct 12 blocked task")));
        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Oct 12 blocked task"))));
    }

    @Test
    void rolledOverTaskBlockedTodayRemainsOnTodayBoardAndStopsTimer() throws Exception {
        if (!hasBoard()) return;
        LocalDate yesterday = LocalDate.now().minusDays(1);
        Task rolledOver = new Task();
        rolledOver.setName("Rolled over task blocked today");
        rolledOver.setCategory(category);
        rolledOver.setPlannedDate(yesterday);
        rolledOver.setPriority(Priority.HIGH);
        rolledOver.setStatus(TaskStatus.IN_PROGRESS);
        rolledOver = tasks.save(rolledOver);

        mvc.perform(post("/tasks/{id}/timer/start", rolledOver.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        mvc.perform(post("/tasks/{id}/progress", rolledOver.getId())
                        .param("status", "BLOCKED")
                        .param("expectedStatus", "IN_PROGRESS")
                        .param("date", LocalDate.now().toString())
                        .param("description", "Blocked by external team")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"))
                .andExpect(jsonPath("$.timerStatus").value("STOPPED"));

        mvc.perform(get("/board"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "column-completed", "Rolled over task blocked today")));
    }

    @Test
    void boardCompletionHonorsRecordedAtAndExposesRollbackTargets() throws Exception {
        if (!hasBoard()) return;
        Task task = createTask("Backdated completion on board", TaskStatus.IN_PROGRESS);
        String date = task.getPlannedDate().toString();
        LocalDateTime recordedAt = task.getPlannedDate().atTime(9, 15);

        mvc.perform(post("/tasks/{id}/progress", task.getId())
                        .param("status", "COMPLETED")
                        .param("expectedStatus", "IN_PROGRESS")
                        .param("date", date)
                        .param("description", "Finished in the morning")
                        .param("recordedAt", recordedAt.toString())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.rollbackStatuses").value(org.hamcrest.Matchers.containsString("IN_PROGRESS")));

        Task completed = tasks.findById(task.getId()).orElseThrow();
        assertThat(completed.getCompletedAt()).isEqualTo(recordedAt);
        assertThat(completed.getCompletionNote()).isEqualTo("Finished in the morning");
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.COMPLETED)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getOccurredAt()).isEqualTo(recordedAt);
                    assertThat(event.getNote()).isEqualTo("Finished in the morning");
                });
    }

    @Test
    void taskCreationLinksToTaskEditorAndMovementUsesProgressEditor() throws Exception {
        Task task = createTask("Progress activity task", TaskStatus.IN_PROGRESS);
        TaskActivity move = activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(),
                category.getName(), category.getColor(), TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                TaskStatus.YET_TO_START, java.time.LocalDateTime.now(), null));
        String prefix = "/tasks/" + task.getId() + "/progress/";
        String creationEdit = prefix + "event/CREATED/edit";
        String moveEdit = prefix + "activity/" + move.getId() + "/edit";

        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "class=\"timeline-edit-hint\" href=\"/tasks/" + task.getId() + "/edit\"", "aria-label=\"Edit task\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(creationEdit)))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Edit creation date")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(moveEdit)))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-timeline-status=\"IN_PROGRESS\"")));
        var createdAt = LocalDateTime.of(2026, 1, 1, 7, 30);
        mvc.perform(post(creationEdit).param("description", "").param("recordedAt", createdAt.toString()))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));
        assertThat(tasks.findById(task.getId()).orElseThrow()).satisfies(saved -> {
            assertThat(saved.getCreatedAt()).isEqualTo(createdAt);
            assertThat(saved.getPlannedDate()).isEqualTo(createdAt.toLocalDate());
        });
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();
        mvc.perform(post(creationEdit).param("description", "Created from the weekly plan"))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));
        mvc.perform(multipart(moveEdit)
                        .file(new MockMultipartFile("files", "notes.txt", "text/plain", "notes".getBytes()))
                        .param("description", "Started the work")
                        .param("recordedAt", "2026-01-01T08:00")
                        .param("linkUrls", "https://example.com/notes"))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        var savedMove = activity.findById(move.getId()).orElseThrow();
        Long noteId = savedMove.getProgressUpdateId();
        assertThat(savedMove.getOccurredAt()).isEqualTo(LocalDateTime.of(2026, 1, 1, 8, 0));
        assertThat(updates.findById(noteId).orElseThrow().getRecordedAt()).isEqualTo(savedMove.getOccurredAt());
        mvc.perform(post(prefix + noteId + "/edit")
                        .param("description", "Started the work")
                        .param("recordedAt", "2026-01-02T08:00"))
                .andExpect(status().is3xxRedirection());
        var milestoneTime = LocalDateTime.of(2026, 1, 2, 8, 0);
        assertThat(updates.findById(noteId).orElseThrow().getRecordedAt()).isEqualTo(milestoneTime);
        assertThat(activity.findById(move.getId()).orElseThrow().getOccurredAt()).isEqualTo(milestoneTime);
        assertThat(attachments.findByProgressUpdateIdOrderByCreatedAtDesc(savedMove.getProgressUpdateId())).hasSize(1);
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(task.getId())).hasSize(1);
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-progress-description=\"Created from the weekly plan\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(">Created from the weekly plan</div>"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(">Started the work</div>")));
    
        mvc.perform(post(prefix + noteId + "/delete"))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));
        assertThat(updates.findById(noteId)).isEmpty();
        var preserved = activity.findById(move.getId()).orElseThrow();
        assertThat(preserved.getOccurredAt()).isEqualTo(milestoneTime);
        assertThat(preserved.getProgressUpdateId()).isNull();
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        mvc.perform(get("/tasks/{id}", task.getId())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(moveEdit)));
    }

    @Test
    void correctingIterationCreationMovesOnlyTheCurrentPlanAndHonorsTheDueDate() throws Exception {
        Task task = createTask("Reschedule iteration", TaskStatus.YET_TO_START);
        LocalDate planned = LocalDate.now().plusDays(2);
        LocalDate due = planned.plusDays(3);
        mvc.perform(post("/tasks/{id}/rework", task.getId())
                        .param("plannedDate", planned.toString()).param("deadline", due.toString()))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));
        var current = activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()).stream()
                .filter(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED
                        && event.getStatus() == TaskStatus.YET_TO_START)
                .findFirst().orElseThrow();
        String edit = "/tasks/" + task.getId() + "/progress/activity/" + current.getId() + "/edit";
        LocalDateTime corrected = planned.plusDays(1).atTime(9, 0);

        mvc.perform(post(edit).param("description", "").param("recordedAt", corrected.toString())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk());
        assertThat(tasks.findById(task.getId()).orElseThrow()).satisfies(saved -> {
            assertThat(saved.getPlannedDate()).isEqualTo(corrected.toLocalDate());
            assertThat(saved.getDeadline()).isEqualTo(due);
        });
        assertThat(iterations.findByTaskIdAndIterationNumber(task.getId(), 2).orElseThrow().getStartedAt())
                .isEqualTo(corrected);

        mvc.perform(post(edit).param("description", "").param("recordedAt", due.plusDays(1).atStartOfDay().toString())
                        .header("Accept", "application/json"))
                .andExpect(status().isBadRequest());
        assertThat(tasks.findById(task.getId()).orElseThrow().getPlannedDate()).isEqualTo(corrected.toLocalDate());
        assertThat(activity.findById(current.getId()).orElseThrow().getOccurredAt()).isEqualTo(corrected);

        mvc.perform(post("/tasks/{id}/progress/event/CREATED/edit", task.getId())
                        .param("description", "").param("recordedAt", planned.minusDays(5).atStartOfDay().toString()))
                .andExpect(redirectedUrl("/tasks/" + task.getId()));
        assertThat(tasks.findById(task.getId()).orElseThrow().getPlannedDate()).isEqualTo(corrected.toLocalDate());
    }

    @Test
    void historyOpensTheCompletedIterationAndBlocksAReworkDateCrossingItsCompletion() throws Exception {
        if (!applicationContext.containsBean("historyController")) return;
        Task task = createTask("History iteration selection", TaskStatus.IN_PROGRESS);
        Long id = task.getId();
        mvc.perform(post("/tasks/{id}/status", id).param("status", "COMPLETED"))
                .andExpect(status().is3xxRedirection());
        TaskActivity completion = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id).get(0);
        mvc.perform(post("/tasks/{id}/rework", id)).andExpect(status().is3xxRedirection());
        TaskActivity rework = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id).get(0);

        var history = org.jsoup.Jsoup.parse(mvc.perform(get("/history").param("event", completion.getId().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.selectFirst(".history-panel-goto").attr("href")).isEqualTo("/tasks/" + id + "?iteration=1");
        assertThat(history.select("#history-task #collapse-1.show")).hasSize(1);

        mvc.perform(post("/tasks/{id}/progress/activity/{eventId}/edit", id, rework.getId())
                        .param("description", "").param("recordedAt", completion.getOccurredAt().minusSeconds(1).toString())
                        .accept("application/json"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/tasks/{id}/iterations/2/delete", id)).andExpect(status().is3xxRedirection());
        assertThat(activity.findById(completion.getId())).isPresent();
    }

    @Test
    void historyKeepsArchivedSessionsAndCountsTheMinimumSessionDuration() throws Exception {
        if (!applicationContext.containsBean("historyController")) return;
        Task task = createTask("Archived session accounting", TaskStatus.IN_PROGRESS);
        Long id = task.getId();
        LocalDateTime start = LocalDateTime.now().minusMinutes(2).withNano(0);
        TaskTimeLog session = timeLogs.save(new TaskTimeLog(task, start, start.plusMinutes(1), 60, "Archived session note"));
        mvc.perform(post("/tasks/{id}/timer/sessions/{sessionId}/edit", id, session.getId())
                        .param("startedAt", start.toString()).param("endedAt", start.toString())
                        .param("note", "Archived session note"))
                .andExpect(status().is3xxRedirection());
        assertThat(timeLogs.findById(session.getId()).orElseThrow().getDurationSeconds()).isEqualTo(1);
        mvc.perform(post("/tasks/{id}/archive", id)).andExpect(status().is3xxRedirection());

        mvc.perform(get("/history/work-summary").param("query", task.getName()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.seconds").value(1));
        mvc.perform(get("/history").param("query", task.getName()).param("action", "SESSION"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Archived session note")));
    }

    @Test
    void correctingCompletionDateUpdatesTaskAndIterationWithoutChangingStatus() throws Exception {
        Task task = createTask("Correct completion", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/status", task.getId()).param("status", "COMPLETED"))
                .andExpect(status().is3xxRedirection());
        LocalDateTime corrected = LocalDateTime.of(2026, 1, 3, 9, 30);

        mvc.perform(post("/tasks/{id}/progress/event/COMPLETED/edit", task.getId())
                        .param("description", "").param("recordedAt", corrected.toString()))
                .andExpect(redirectedUrl("/tasks/" + task.getId()))
                .andExpect(flash().attribute("success", "Timeline date saved"));

        assertThat(tasks.findById(task.getId())).get().satisfies(saved -> {
            assertThat(saved.getStatus()).isEqualTo(TaskStatus.COMPLETED);
            assertThat(saved.getCompletedAt()).isEqualTo(corrected);
        });
        assertThat(iterations.findByTaskIdAndIterationNumber(task.getId(), 1)).get()
                .satisfies(iteration -> assertThat(iteration.getCompletedAt()).isEqualTo(corrected));
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId())).singleElement()
                .satisfies(event -> assertThat(event.getOccurredAt()).isEqualTo(corrected));
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();
    }

    @Test
    void movingInProgressAfterCompletionRequiresConfirmationBeforeStartingRework() throws Exception {
        Task task = createTask("Reopen from timeline", TaskStatus.IN_PROGRESS);
        var originalStart = task.getCreatedAt().minusHours(1);
        var originalMove = activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(),
                category.getName(), category.getColor(), TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                TaskStatus.YET_TO_START, originalStart, null));
        var persistedStart = activity.findById(originalMove.getId()).orElseThrow().getOccurredAt();
        String edit = "/tasks/" + task.getId() + "/progress/activity/" + originalMove.getId() + "/edit";
        mvc.perform(post("/tasks/{id}/status", task.getId()).param("status", "COMPLETED"))
                .andExpect(status().is3xxRedirection());
        var completedAt = tasks.findById(task.getId()).orElseThrow().getCompletedAt();
        var restartDate = completedAt.plusDays(1);

        mvc.perform(post(edit).param("description", "Started the rework")
                        .param("recordedAt", restartDate.toString()).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isConflict());
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();

        mvc.perform(post(edit).param("description", "Started the rework")
                        .param("recordedAt", restartDate.toString()).param("confirmedCompletion", completedAt.toString()))
                .andExpect(redirectedUrl("/tasks/" + task.getId()))
                .andExpect(flash().attribute("success", "Task reopened as iteration 2"));

        assertThat(tasks.findById(task.getId()).orElseThrow()).satisfies(reopened -> {
            assertThat(reopened.getIteration()).isEqualTo(2);
            assertThat(reopened.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
            assertThat(reopened.getCompletedAt()).isNull();
            assertThat(reopened.getDescription()).isEqualTo("Started the rework");
            assertThat(reopened.getPlannedDate()).isEqualTo(task.getPlannedDate());
        });
        assertThat(iterations.findByTaskIdAndIterationNumber(task.getId(), 1).orElseThrow().getCompletedAt())
                .isEqualTo(completedAt);
        assertThat(iterations.findByTaskIdAndIterationNumber(task.getId(), 2).orElseThrow().getStartedAt())
                .isEqualTo(restartDate);
        assertThat(activity.findById(originalMove.getId()).orElseThrow().getOccurredAt())
                .isEqualTo(persistedStart);
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()).get(0)).satisfies(event -> {
            assertThat(event.getPreviousStatus()).isEqualTo(TaskStatus.COMPLETED);
            assertThat(event.getOccurredAt()).isEqualTo(restartDate);
            var note = updates.findById(event.getProgressUpdateId()).orElseThrow();
            assertThat(note.getIteration()).isEqualTo(2);
            assertThat(note.getDescription()).isEqualTo("Started the rework");
        });

        mvc.perform(post(edit).param("description", "Started the rework")
                        .param("recordedAt", restartDate.toString()).param("confirmedCompletion", completedAt.toString())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isConflict());
        assertThat(tasks.findById(task.getId()).orElseThrow().getIteration()).isEqualTo(2);
    }

    @Test
    void taskNotesAutosaveUpdatesOnlyTheDescription() throws Exception {
        Task task = createTask("Task with notes", TaskStatus.COMPLETED);
        task.setDescription("Original notes");
        task.setCompletionNote("Delivered");
        tasks.save(task);

        String notes = "**First line**\nSecond line <with markup>";
        mvc.perform(post("/tasks/{id}/notes", task.getId()).param("description", notes))
                .andExpect(status().isNoContent());
        assertThat(tasks.findById(task.getId()).orElseThrow()).satisfies(saved -> {
            assertThat(saved.getDescription()).isEqualTo(notes);
            assertThat(saved.getCompletionNote()).isEqualTo("Delivered");
            assertThat(saved.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        });
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "id=\"taskNotesView\" class=\"timeline-note-box\" data-note-text", "**First line**\nSecond line &lt;with markup&gt;</div>",
                        "id=\"taskNotesEditor\" hidden", "id=\"taskNotes\"",
                        "**First line**\nSecond line &lt;with markup&gt;</textarea>", "Delivered")));

        mvc.perform(post("/tasks/{id}/notes", task.getId())
                        .param("description", "x".repeat(Task.MAX_DESCRIPTION_LENGTH + 1)))
                .andExpect(status().isBadRequest());
        assertThat(tasks.findById(task.getId()).orElseThrow().getDescription()).isEqualTo(notes);

        mvc.perform(post("/tasks/{id}/notes", task.getId()).param("description", ""))
                .andExpect(status().isNoContent());
        assertThat(tasks.findById(task.getId()).orElseThrow().getDescription()).isEmpty();
    }

    @Test
    void taskTimerStartPauseStopLifecycle() throws Exception {
        Task task = createTask("Feature development task", TaskStatus.IN_PROGRESS);

        // Verify task detail page displays the Progress timeline on the left and Task Timer above Notes and Resources
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "Progress timeline", "id=\"taskDetailTimerSection\"", "id=\"taskNotesTitle\"", "id=\"taskResourcesTitle\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"timerTotalValue\">00:00:00")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"timerSessionsCount\">0")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("btn-timer-start")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("btn-timer-pause")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("btn-timer-stop")));

        // Start timer via AJAX
        mvc.perform(post("/tasks/{id}/timer/start", task.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        Task runningTask = tasks.findById(task.getId()).orElseThrow();
        assertThat(runningTask.getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);
        assertThat(runningTask.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);

        if (hasBoard()) {
            mvc.perform(get("/board"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                            "Active timers (1)", "Total running", runningTask.getName(), "Working on", "data-board-session",
                            "/timer/pause", "/timer/stop", "Timer details", "Total today")));
        }

        // Check active timer endpoint
        mvc.perform(get("/tasks/timer/active")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasActive").value(true))
                .andExpect(jsonPath("$.taskId").value(task.getId()));

        // Check status endpoint
        mvc.perform(get("/tasks/{id}/timer/status", task.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        // Pause timer
        mvc.perform(post("/tasks/{id}/timer/pause", task.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("PAUSED"));

        Task pausedTask = tasks.findById(task.getId()).orElseThrow();
        assertThat(pausedTask.getTimerStatus()).isEqualTo(TaskTimerStatus.PAUSED);

        // Resume timer
        mvc.perform(post("/tasks/{id}/timer/start", task.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        // Stop timer
        mvc.perform(post("/tasks/{id}/timer/stop", task.getId())
                        .param("note", "Completed sprint task iteration")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("STOPPED"));

        Task stoppedTask = tasks.findById(task.getId()).orElseThrow();
        assertThat(stoppedTask.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(stoppedTask.getTimerStartedAt()).isNull();

        // Verify task time log was created
        var logs = timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId());
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getNote()).isEqualTo("Completed sprint task iteration");

        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"timerSessionsCount\">1")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("id=\"timerHistoryContainer\""))))
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "Progress timeline", "timeline-work-sessions", "Work sessions (1)",
                        "Total: " + logs.get(0).getFormattedDuration(), "Session 1", "Completed sprint task iteration")));

        var session = logs.get(0);
        mvc.perform(post("/tasks/{id}/timer/sessions/{sessionId}/note", task.getId(), session.getId())
                        .param("note", "Updated session details"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "#work-session-" + session.getId()));
        assertThat(timeLogs.findById(session.getId())).hasValueSatisfying(updated -> {
            assertThat(updated.getNote()).isEqualTo("Updated session details");
            assertThat(updated.getDurationSeconds()).isEqualTo(session.getDurationSeconds());
        });

        // Verify tasks list page displays Time spent column
        mvc.perform(get("/tasks"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Time spent")));
    }

    @Test
    void taskTimelineDeletesWorkSessionsAndRollsBackTheLatestStatus() throws Exception {
        Task task = createTask("Correctable timeline", TaskStatus.YET_TO_START);
        long id = task.getId();
        mvc.perform(post("/tasks/{id}/status", id).param("status", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/status", id).param("status", "COMPLETED"))
                .andExpect(status().is3xxRedirection());

        Task completed = tasks.findById(id).orElseThrow();
        completed.setTotalTimeSpentSeconds(600);
        tasks.save(completed);
        TaskTimeLog session = timeLogs.save(new TaskTimeLog(completed,
                completed.getCompletedAt().minusMinutes(10), completed.getCompletedAt(), 600, null));

        var completion = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id).stream()
                .filter(event -> event.getAction() == TaskActivity.Action.COMPLETED).findFirst().orElseThrow();
        String detail = mvc.perform(get("/tasks/{id}", id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(detail).contains("Delete Session 1", "<span>delete</span>",
                "/tasks/" + id + "/timeline/" + completion.getId() + "/delete");

        mvc.perform(post("/tasks/{id}/timer/sessions/{sessionId}/delete", id, session.getId()))
                .andExpect(redirectedUrl("/tasks/" + id));
        assertThat(timeLogs.findById(session.getId())).isEmpty();
        assertThat(tasks.findById(id).orElseThrow().getTotalTimeSpentSeconds()).isZero();

        mvc.perform(post("/tasks/{id}/timeline/{activityId}/delete", id, completion.getId()))
                .andExpect(redirectedUrl("/tasks/" + id));
        assertThat(activity.findById(completion.getId())).isEmpty();
        Task reopened = tasks.findById(id).orElseThrow();
        assertThat(reopened.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(reopened.getCompletedAt()).isNull();

        var started = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id).stream()
                .filter(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED).findFirst().orElseThrow();
        mvc.perform(post("/tasks/{id}/timeline/{activityId}/delete", id, started.getId()))
                .andExpect(redirectedUrl("/tasks/" + id));
        assertThat(tasks.findById(id).orElseThrow().getStatus()).isEqualTo(TaskStatus.YET_TO_START);
    }

    @Test
    void historyRendersTheSharedEditableTaskTimelineAndKeepsItsFiltersAfterEdits() throws Exception {
        if (!applicationContext.containsBean("historyController")) return;
        Task task = createTask("History timeline parity", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .param("status", "COMPLETED").param("completionNote", "First iteration shipped"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .param("status", "IN_PROGRESS").header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("YET_TO_START"));
        Long eventId = activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()).get(0).getId();
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .file(new MockMultipartFile("files", "history-note.txt", "text/plain", "example".getBytes()))
                        .param("description", "Current iteration update").param("reminder", "Follow up tomorrow")
                        .param("linkUrls", "https://example.com/history"))
                .andExpect(status().is3xxRedirection());
        var update = updates.findByTaskIdOrderByRecordedAtDesc(task.getId()).get(0);
        LocalDateTime start = LocalDateTime.now().minusHours(1).withNano(0);
        var session = timeLogs.save(new TaskTimeLog(task, start, start.plusMinutes(20), 1200, "Reviewed the changes"));
        mvc.perform(post("/tasks/{id}/status", task.getId()).param("status", "BLOCKED"))
                .andExpect(status().is3xxRedirection());
        var blocked = activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()).stream()
                .filter(item -> item.getStatus() == TaskStatus.BLOCKED).findFirst().orElseThrow();
        String sessionDeleteUrl = "/tasks/" + task.getId() + "/timer/sessions/" + session.getId() + "/delete";
        String statusDeleteUrl = "/tasks/" + task.getId() + "/timeline/" + blocked.getId() + "/delete";

        var page = mvc.perform(get("/history").param("event", eventId.toString()).param("view", "timeline"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history-shared-timeline")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history-panel-title")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history-panel-actions")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"historyQuery\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("history-panel-goto")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("title=\"Go to task\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-label=\"Go to task\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Current iteration update")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Follow up tomorrow")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Rename history-note.txt")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("https://example.com/history")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Previous iterations history")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("First iteration shipped")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Edit Session 1")))
                .andReturn().getResponse().getContentAsString();
        var historyDocument = org.jsoup.Jsoup.parse(page);
        var progressActions = historyDocument.select("#history-task [data-detail-progress-trigger]");
        assertThat(progressActions).extracting(action -> action.attr("data-progress-status"))
                .containsExactly("YET_TO_START", "IN_PROGRESS", "COMPLETED", "BLOCKED", "");
        assertThat(historyDocument.selectFirst("#history-task [data-timeline-root]").attr("data-task-status"))
                .isEqualTo("BLOCKED");
        for (String location : List.of("#history-feed", "#history-task")) {
            for (String deleteUrl : List.of(sessionDeleteUrl, statusDeleteUrl)) {
                var deleteForm = historyDocument.selectFirst(location + " form[action='" + deleteUrl + "']");
                assertThat(deleteForm).isNotNull();
                assertThat(deleteForm.selectFirst("input[name=redirectUrl]").val())
                        .contains("event=" + eventId, "view=timeline", "#history-task");
            }
        }

        String history = "/history?event=" + eventId + "&view=timeline&query=History%20timeline#history-task";
        mvc.perform(post("/tasks/{id}/progress", task.getId())
                        .param("description", "Added in History").param("redirectUrl", history))
                .andExpect(redirectedUrl(history));
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId()))
                .anyMatch(item -> "Added in History".equals(item.getDescription()));
        mvc.perform(post("/tasks/{id}/progress/{progressId}/edit", task.getId(), update.getId())
                        .param("description", "Edited in History").param("redirectUrl", history))
                .andExpect(redirectedUrl(history));
        mvc.perform(post("/tasks/{id}/timer/sessions/{sessionId}/edit", task.getId(), session.getId())
                        .param("startedAt", start.toString()).param("endedAt", start.plusMinutes(20).toString())
                        .param("note", "Session edited in History").param("redirectUrl", history))
                .andExpect(redirectedUrl(history));
        mvc.perform(post(sessionDeleteUrl).param("redirectUrl", history)).andExpect(redirectedUrl(history));
        mvc.perform(post(statusDeleteUrl).param("redirectUrl", history)).andExpect(redirectedUrl(history));
        assertThat(timeLogs.findById(session.getId())).isEmpty();
        assertThat(activity.findById(blocked.getId())).isEmpty();
    }

    @Test
    void sharedProgressFormCanRestoreStatusFromHistory() throws Exception {
        Task task = createTask("Restore an earlier status in History", TaskStatus.YET_TO_START);
        taskService.updateStatus(task.getId(), TaskStatus.IN_PROGRESS, null);
        taskService.updateStatus(task.getId(), TaskStatus.COMPLETED, null);
        String history = "/history?view=timeline#history-task";

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "IN_PROGRESS").param("expectedStatus", "COMPLETED")
                        .param("completionTransition", "REMOVE_COMPLETION").param("redirectUrl", history))
                .andExpect(redirectedUrl(history));

        assertThat(tasks.findById(task.getId())).hasValueSatisfying(restored -> {
            assertThat(restored.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
            assertThat(restored.getIteration()).isEqualTo(1);
        });
        assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();
    }

    @Test
    void taskTimelineHidesExistingGenericUpdatesAndKeepsWorkSessions() throws Exception {
        Task task = createTask("Task with a work session", TaskStatus.IN_PROGRESS);
        LocalDateTime start = task.getCreatedAt().plusHours(1);
        LocalDateTime end = start.plusMinutes(20);
        timeLogs.save(new TaskTimeLog(task, start, end, 1200, "Recorded work"));
        activity.save(new TaskActivity(task.getId(), task.getName(), task.getCategory().getId(),
                task.getCategory().getName(), task.getCategory().getColor(), TaskActivity.Action.UPDATED,
                TaskStatus.IN_PROGRESS, null, end, null));
        activity.save(new TaskActivity(task.getId(), task.getName(), task.getCategory().getId(),
                task.getCategory().getName(), task.getCategory().getColor(), TaskActivity.Action.UPDATED,
                TaskStatus.IN_PROGRESS, null, end.plusHours(1), "Old task edit note"));

        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Recorded work")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(">Task updated</strong>"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Old task edit note"))));
    }

    @Test
    void editingWorkSessionNotePreservesSecondsAndRecordedDuration() throws Exception {
        Task task = createTask("Edit a short work session", TaskStatus.IN_PROGRESS);
        task.setTotalTimeSpentSeconds(30);
        tasks.save(task);
        LocalDateTime started = LocalDate.now().atTime(14, 10, 5, 500_000_000);
        LocalDateTime ended = started.plusSeconds(45);
        var session = timeLogs.save(new TaskTimeLog(task, started, ended, 30, "Original note"));

        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "data-started-at=\"" + started.withNano(0) + "\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "data-ended-at=\"" + ended.withNano(0) + "\"")));

        mvc.perform(post("/tasks/{id}/timer/sessions/{sessionId}/edit", task.getId(), session.getId())
                        .param("startedAt", started.withNano(0).toString())
                        .param("endedAt", ended.withNano(0).toString())
                        .param("note", "Updated note"))
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "#work-session-" + session.getId()));

        assertThat(timeLogs.findById(session.getId())).hasValueSatisfying(saved -> {
            assertThat(saved.getStartedAt()).isEqualTo(started);
            assertThat(saved.getEndedAt()).isEqualTo(ended);
            assertThat(saved.getNote()).isEqualTo("Updated note");
            assertThat(saved.getDurationSeconds()).isEqualTo(30);
        });
        assertThat(tasks.findById(task.getId()).orElseThrow().getTotalTimeSpentSeconds()).isEqualTo(30);
    }

    @Test
    void concurrentStopRequestsSaveOneSession() throws Exception {
        Task task = createTask("Stop the same timer", TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerSessionStartedAt(LocalDateTime.now().minusMinutes(2));
        task.setTimerAccumulatedSeconds(60);
        tasks.save(task);

        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        java.util.concurrent.Callable<Void> stop = () -> {
            ready.countDown();
            assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
            mvc.perform(post("/tasks/{id}/timer/stop", task.getId()).accept("application/json"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.timerStatus").value("STOPPED"));
            return null;
        };
        try {
            var first = executor.submit(stop);
            var second = executor.submit(stop);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())).hasSize(1);
        assertThat(tasks.findById(task.getId()).orElseThrow().getTotalTimeSpentSeconds()).isEqualTo(60);
    }

    @Test
    void editingACompletedTaskPreservesEarlierCompletionDates() throws Exception {
        Task task = createTask("Task completed twice", TaskStatus.COMPLETED);
        LocalDateTime current = LocalDateTime.of(2026, 6, 30, 12, 0);
        LocalDateTime earlier = current.minusDays(2);
        task.setCompletedAt(current);
        task.setIteration(2);
        tasks.save(task);
        for (LocalDateTime date : List.of(earlier, current)) {
            activity.save(new TaskActivity(task.getId(), task.getName(), category.getId(), category.getName(),
                    category.getColor(), TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED,
                    TaskStatus.IN_PROGRESS, date, null));
        }

        mvc.perform(post("/tasks/save")
                        .param("id", task.getId().toString())
                        .param("name", "Renamed completed task")
                        .param("plannedDate", task.getPlannedDate().toString())
                        .param("categoryId", category.getId().toString())
                        .param("priority", task.getPriority().name())
                        .param("status", "COMPLETED"))
                .andExpect(status().is3xxRedirection());
        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .filteredOn(event -> event.getAction() == TaskActivity.Action.COMPLETED)
                .extracting(TaskActivity::getOccurredAt)
                .containsExactly(current, earlier);
        assertThat(tasks.findById(task.getId()).orElseThrow().getName()).isEqualTo("Renamed completed task");
    }

    @Test
    void completingFromEditStopsTheTimerAndRecordsTheIteration() throws Exception {
        Task task = createTask("Complete from edit", TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerAccumulatedSeconds(60);
        task.setTimerSessionStartedAt(LocalDateTime.now().minusMinutes(2));
        task.setTimerSessionNote("Focus session");
        tasks.save(task);

        mvc.perform(post("/tasks/save")
                        .param("id", task.getId().toString())
                        .param("name", task.getName())
                        .param("plannedDate", task.getPlannedDate().toString())
                        .param("categoryId", category.getId().toString())
                        .param("priority", task.getPriority().name())
                        .param("status", "COMPLETED")
                        .param("completionNote", "Done from edit"))
                .andExpect(status().is3xxRedirection());

        Task completed = tasks.findById(task.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(completed.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())).singleElement()
                .satisfies(log -> assertThat(log.getNote()).isEqualTo("Focus session"));
        assertThat(iterations.findByTaskIdOrderByIterationNumberAsc(task.getId())).singleElement()
                .satisfies(iteration -> assertThat(iteration.getCompletionNote()).isEqualTo("Done from edit"));
    }

    @Test
    void batchCompletionAcceptsAFullPageInOneRequest() throws Exception {
        String[] ids = new String[500];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = createTask("Batch task " + (i + 1), TaskStatus.IN_PROGRESS).getId().toString();
        }
        mvc.perform(post("/tasks/complete-selected").param("ids", ids).accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        assertThat(tasks.countByStatusAndArchivedFalse(TaskStatus.COMPLETED)).isEqualTo(ids.length);
    }

    @Test
    void batchCompletionRollsBackWhenASelectedTaskIsMissing() throws Exception {
        Task task = createTask("Still in progress after failed batch", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/complete-selected")
                        .param("ids", task.getId().toString(), Long.toString(Long.MAX_VALUE))
                        .accept("application/json"))
                .andExpect(status().isNotFound());
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(iterations.findByTaskIdOrderByIterationNumberAsc(task.getId())).isEmpty();
    }

    @Test
    void overdueCompletionUsesTheTaskStatusEndpoint() throws Exception {
        Task task = createTask("Overdue completion", TaskStatus.IN_PROGRESS);
        task.setPlannedDate(LocalDate.now().minusDays(2));
        task.setDeadline(LocalDate.now().minusDays(1));
        tasks.save(task);

        String statusPath = "/tasks/" + task.getId() + "/status";
        mvc.perform(get("/overdue"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("action=\"" + statusPath + "\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-overdue-completion")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-url=\"/tasks/complete-selected\"")));
        mvc.perform(post(statusPath).param("status", "COMPLETED").accept("application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.COMPLETED);
    }

    @Test
    void testMultipleTasksRunningSimultaneously() throws Exception {
        Task taskA = createTask("Concurrent Task Alpha", TaskStatus.IN_PROGRESS);
        Task taskB = createTask("Concurrent Task Beta", TaskStatus.IN_PROGRESS);

        // Start timer on Task A
        mvc.perform(post("/tasks/{id}/timer/start", taskA.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        // Start timer on Task B (both should now run concurrently)
        mvc.perform(post("/tasks/{id}/timer/start", taskB.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));

        // Verify both tasks have RUNNING status in the database
        Task refreshedA = tasks.findById(taskA.getId()).orElseThrow();
        Task refreshedB = tasks.findById(taskB.getId()).orElseThrow();
        assertThat(refreshedA.getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);
        assertThat(refreshedB.getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);

        // Query multi-timer active endpoint
        mvc.perform(get("/tasks/timer/active")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasActive").value(true))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.activeTasks").isArray())
                .andExpect(jsonPath("$.activeTasks.length()").value(2));

        // Verify Board view reflects both active timers
        if (hasBoard()) {
            mvc.perform(get("/board"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                            "Active timers (2)", "Concurrent Task Alpha", "Concurrent Task Beta",
                            "/timer/pause", "/timer/stop")));
        }

        // Pause Task A - Task B should continue running
        mvc.perform(post("/tasks/{id}/timer/pause", taskA.getId())
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("PAUSED"));

        assertThat(tasks.findById(taskA.getId()).orElseThrow().getTimerStatus()).isEqualTo(TaskTimerStatus.PAUSED);
        assertThat(tasks.findById(taskB.getId()).orElseThrow().getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);

        // Active timer endpoint should now report 1 active timer by default
        mvc.perform(get("/tasks/timer/active")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasActive").value(true))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.taskId").value(taskB.getId()));

        // Including paused timers keeps both Task B (RUNNING) and Task A (PAUSED) visible for the board
        mvc.perform(get("/tasks/timer/active")
                        .param("includePaused", "true")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasActive").value(true))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.activeTasks[0].taskId").value(taskB.getId()))
                .andExpect(jsonPath("$.activeTasks[0].timerStatus").value("RUNNING"))
                .andExpect(jsonPath("$.activeTasks[1].taskId").value(taskA.getId()))
                .andExpect(jsonPath("$.activeTasks[1].timerStatus").value("PAUSED"));

        if (hasBoard()) {
            mvc.perform(get("/board"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                            "Active timers (2)", "Concurrent Task Beta", "Working on",
                            "Concurrent Task Alpha", "Paused")));
        }

        // Stop Task B
        mvc.perform(post("/tasks/{id}/timer/stop", taskB.getId())
                        .param("note", "Finished Task Beta work session")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("STOPPED"));

        // Stop Task A
        mvc.perform(post("/tasks/{id}/timer/stop", taskA.getId())
                        .param("note", "Finished Task Alpha work session")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timerStatus").value("STOPPED"));

        // Verify time logs recorded for both tasks
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(taskA.getId())).hasSize(1);
        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(taskB.getId())).hasSize(1);
    }

    @Test
    void overnightTimerKeepsItsSessionAndAllocatesTimeToEachDay() throws Exception {
        LocalDate today = LocalDate.now();
        var midnight = today.atStartOfDay();
        var start = midnight.minusSeconds(30);
        Task task = createTask("Overnight timer", TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(start);
        task.setTimerSessionStartedAt(start);
        tasks.save(task);

        mvc.perform(get("/tasks/{id}/timer/status", task.getId()))
                .andExpect(jsonPath("$.activeSessionSeconds").value(org.hamcrest.Matchers.greaterThanOrEqualTo(30)));
        mvc.perform(post("/tasks/{id}/timer/pause", task.getId()).header("Accept", "application/json"))
                .andExpect(jsonPath("$.timerStatus").value("PAUSED"));
        Task paused = tasks.findById(task.getId()).orElseThrow();
        assertThat(paused.getTimerDailySeconds()).containsEntry(today.minusDays(1), 30L);
        assertThat(paused.getTimerDailySeconds().getOrDefault(today, 0L))
                .isEqualTo(paused.getTimerAccumulatedSeconds() - 30);
        mvc.perform(post("/tasks/{id}/timer/start", task.getId()).header("Accept", "application/json"))
                .andExpect(jsonPath("$.timerStatus").value("RUNNING"));
        mvc.perform(get("/tasks/timer/active").param("includeDayTotals", "true"))
                .andExpect(jsonPath("$.activeTasks[0].todayBaseSeconds")
                        .value(org.hamcrest.Matchers.is((int) (paused.getTimerAccumulatedSeconds() - 30))));
        mvc.perform(post("/tasks/{id}/timer/stop", task.getId()).header("Accept", "application/json"))
                .andExpect(jsonPath("$.timerStatus").value("STOPPED"));

        var log = timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId()).get(0);
        assertThat(log.getStartedAt()).isEqualTo(start);
        assertThat(log.secondsOn(today.minusDays(1))).isEqualTo(30);
        assertThat(log.secondsOn(today)).isEqualTo(log.getDurationSeconds() - 30);
    }

    @Test
    void stoppingWorkSessionPreservesStartAndWrapUpNotes() throws Exception {
        Task task = createTask("Work session with start and stop notes", TaskStatus.IN_PROGRESS);
        String startNote = "a".repeat(500);
        String wrapUpNote = "b".repeat(500);

        mvc.perform(post("/tasks/{id}/timer/start", task.getId()).header("Accept", "application/json")
                        .param("note", startNote))
                .andExpect(status().isOk());
        mvc.perform(post("/tasks/{id}/timer/stop", task.getId()).header("Accept", "application/json")
                        .param("note", wrapUpNote))
                .andExpect(status().isOk());

        assertThat(timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())).singleElement()
                .extracting(TaskTimeLog::getNote).isEqualTo(startNote + "\n\n" + wrapUpNote);
    }

    @Test
    void timerCannotStartOutsideInProgress() throws Exception {
        for (TaskStatus status : List.of(TaskStatus.YET_TO_START, TaskStatus.COMPLETED, TaskStatus.BLOCKED)) {
            Task task = createTask("Timer unavailable for " + status.getLabel(), status);
            mvc.perform(post("/tasks/{id}/timer/start", task.getId()).header("Accept", "application/json"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false));
            Task unchanged = tasks.findById(task.getId()).orElseThrow();
            assertThat(unchanged.getStatus()).isEqualTo(status);
            assertThat(unchanged.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        }
    }

    @Test
    void dashboardCalendarHidesDatesOutsideSelectedMonth() throws Exception {
        mvc.perform(get("/dashboard").param("date", "2026-11-01"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("calendarOpeningWeek", LocalDate.of(2026, 10, 26)))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-date=\"2026-11-01\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-date=\"2026-11-30\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("data-date=\"2026-10-31\""))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("data-date=\"2026-12-01\""))));
    }

    @Test
    void tasksPageRendersFilterMemoryAttributesAndClearLinks() throws Exception {
        createTask("Filter test task", TaskStatus.IN_PROGRESS);

        mvc.perform(get("/tasks").param("category", category.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-clear-filter=\"tasks\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("clear=true")));
    }

    @Test
    void tasksFilterByInclusivePlannedDateRange() throws Exception {
        LocalDate first = LocalDate.now().plusDays(2);
        LocalDate last = first.plusDays(2);
        var plannedDays = Map.of("Before range", first.minusDays(1), "First day", first,
                "Last day", last, "After range", last.plusDays(1));
        for (var entry : plannedDays.entrySet()) {
            Task task = createTask(entry.getKey(), TaskStatus.IN_PROGRESS);
            task.setPlannedDate(entry.getValue());
            tasks.save(task);
        }

        mvc.perform(get("/tasks").param("status", "IN_PROGRESS")
                        .param("from", first.toString()).param("to", last.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("resultCount", 2))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("First day")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Last day")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Before range"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("After range"))));

        mvc.perform(get("/tasks").param("from", last.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("resultCount", 2));
        mvc.perform(get("/tasks").param("from", last.toString()).param("to", first.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("resultCount", 0))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Check the date range")));
    }

    @Test
    void historyPageRendersFilterMemoryAttributesAndClearLinks() throws Exception {
        mvc.perform(get("/history").param("category", category.getId().toString()).param("sort", "oldest"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("value=\"oldest\" selected=\"selected\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-clear-filter=\"history\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("sort=oldest&amp;view=list&amp;clear=true")));
    }

    @Test
    void dashboardKeepsTheDefaultWeekWhenTodayIsExplicitlySelected() throws Exception {
        LocalDate today = LocalDate.now();
        LocalDate monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        LocalDate firstMonthWeek = today.withDayOfMonth(1)
                .with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        LocalDate preferred = today.getDayOfWeek().getValue() <= 3 ? monday.minusWeeks(1) : monday;
        LocalDate expected = preferred.isBefore(firstMonthWeek) ? firstMonthWeek : preferred;
        mvc.perform(get("/dashboard").param("date", today.toString()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("calendarOpeningWeek", expected));
    }

    @Test
    void progressUpdateCustomDateAndRemovalWorkflow() throws Exception {
        Task task = createTask("Progress Date & Remove Task", TaskStatus.IN_PROGRESS);

        // 1. Add progress update with custom recordedAt date
        LocalDateTime pastDate = LocalDateTime.of(2026, 11, 15, 14, 30);
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("description", "Initial progress logged in the past")
                        .param("reminder", "Don't forget tests")
                        .param("recordedAt", pastDate.toString())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        var progressList = updates.findByTaskIdOrderByRecordedAtDesc(task.getId());
        assertThat(progressList).hasSize(1);
        ProgressUpdate initialUpdate = progressList.get(0);
        assertThat(initialUpdate.getDescription()).isEqualTo("Initial progress logged in the past");
        assertThat(initialUpdate.getRecordedAt()).isEqualTo(pastDate);

        // 2. View task detail - verify date is rendered and delete url is present
        mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-progress-recorded-at=\"2026-11-15T14:30\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/tasks/" + task.getId() + "/progress/" + initialUpdate.getId() + "/delete")));

        // 3. Edit the progress update date and description
        LocalDateTime updatedDate = LocalDateTime.of(2026, 11, 18, 9, 15);
        mvc.perform(post("/tasks/{taskId}/progress/{progressId}/edit", task.getId(), initialUpdate.getId())
                        .param("description", "Updated progress description")
                        .param("reminder", "Updated reminder")
                        .param("recordedAt", updatedDate.toString())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ProgressUpdate refreshed = updates.findById(initialUpdate.getId()).orElseThrow();
        assertThat(refreshed.getDescription()).isEqualTo("Updated progress description");
        assertThat(refreshed.getRecordedAt()).isEqualTo(updatedDate);

        // 4. Delete the progress update
        mvc.perform(post("/tasks/{taskId}/progress/{progressId}/delete", task.getId(), initialUpdate.getId())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(updates.findById(initialUpdate.getId())).isEmpty();
    }

    @Test
    void blockedTaskIsNotConsideredOverdue() throws Exception {
        Task task = createTask("Blocked Task Test", TaskStatus.IN_PROGRESS);
        task.setDeadline(LocalDate.now().minusDays(2));
        task = tasks.save(task);

        // While IN_PROGRESS, past deadline means it's overdue
        assertThat(task.isOverdue()).isTrue();
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("overduePreview", org.hamcrest.Matchers.hasSize(1)));
        mvc.perform(get("/overdue"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Blocked Task Test")));

        // Move to BLOCKED
        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .param("status", "BLOCKED")
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk());

        Task updated = tasks.findById(task.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(TaskStatus.BLOCKED);
        assertThat(updated.isOverdue()).isFalse();

        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("overduePreview", org.hamcrest.Matchers.empty()));

        // Overdue page should NOT include the blocked task
        mvc.perform(get("/overdue"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Blocked Task Test"))));
    }

    @Test
    void dashboardIncludesUnfinishedPastTasksAndExcludesFutureTasks() throws Exception {
        LocalDate today = LocalDate.now();
        // Create an uncompleted task planned in the past (which used to roll over into forBoard)
        Task pastTask = createTask("Past uncompleted task", TaskStatus.IN_PROGRESS);
        pastTask.setPlannedDate(today.minusDays(2));
        pastTask.setDeadline(today.plusDays(5));
        tasks.save(pastTask);

        // Create a task planned for tomorrow
        Task tomorrowTask = createTask("Tomorrow task", TaskStatus.YET_TO_START);
        tomorrowTask.setPlannedDate(today.plusDays(1));
        tomorrowTask.setDeadline(today.plusDays(2));
        tasks.save(tomorrowTask);

        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("todayCount", 1))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Tomorrow task"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Tasks today")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Past uncompleted task")));
    }

    @Test
    void dashboardShowsTodayCompletedCount() throws Exception {
        LocalDate today = LocalDate.now();

        // 1. Initially with no completed tasks, todayCompletedCount is 0
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("todayCompletedCount", 0))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-valuenow=\"0\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Completed today")));

        // 2. Create a task planned for today that is completed
        Task todayCompleted = createTask("Today completed task", TaskStatus.COMPLETED);
        todayCompleted.setCompletedAt(today.atTime(10, 30));
        tasks.save(todayCompleted);

        Task active = createTask("Today active task", TaskStatus.IN_PROGRESS);
        Task pending = createTask("Today pending task", TaskStatus.YET_TO_START);
        Task blocked = createTask("Today blocked task", TaskStatus.BLOCKED);

        // 4. Create a past task that was finished today
        Task pastCompletedToday = createTask("Past task finished today", TaskStatus.COMPLETED);
        pastCompletedToday.setPlannedDate(today.minusDays(3));
        pastCompletedToday.setDeadline(today.minusDays(1));
        pastCompletedToday.setCompletedAt(today.atTime(11, 0));
        tasks.save(pastCompletedToday);

        Task unrelated = createTask("Completed on a different date", TaskStatus.COMPLETED);
        unrelated.setPlannedDate(today.minusDays(5));
        unrelated.setCompletedAt(today.minusDays(5).atTime(10, 0));
        tasks.save(unrelated);

        Task priorWeek = createTask("Prior week planned task", TaskStatus.YET_TO_START);
        priorWeek.setPlannedDate(today.minusWeeks(1));
        tasks.save(priorWeek);
        Task priorWeekCompleted = createTask("Prior week completed task", TaskStatus.COMPLETED);
        priorWeekCompleted.setPlannedDate(today.minusWeeks(1));
        priorWeekCompleted.setCompletedAt(today.minusWeeks(1).atTime(10, 0));
        tasks.save(priorWeekCompleted);
        timeLogs.save(new TaskTimeLog(active, today.minusDays(1).atTime(9, 0),
                today.minusDays(1).atTime(10, 15), 4500, null));

        // 5. Verify the planned and completed counts and the tasks displayed for today.
        MvcResult dashboard = mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("todayCompletedCount", 2))
                .andExpect(model().attribute("todayCount", 5))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-valuenow=\"40\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("+60% vs prior week")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<dd>67%</dd>")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<dd>1h 15m</dd>")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("2 of 5 completed (40%)")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Today completed task")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Past task finished today")))
                .andReturn();

        @SuppressWarnings("unchecked")
        List<Task> dateTasks = (List<Task>) dashboard.getModelAndView().getModel().get("todayTasks");
        assertThat(dateTasks).extracting(Task::getId).containsExactlyInAnyOrder(
                pending.getId(), active.getId(), todayCompleted.getId(), pastCompletedToday.getId(), priorWeek.getId());

        mvc.perform(get("/dashboard").param("date", today.minusDays(5).toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aria-valuenow=\"50\"")));
    }

    @Test
    void workspaceSearchMatchesRelatedContentAndRanksTaskNamesFirst() throws Exception {
        Task related = createTask("Review delivery", TaskStatus.IN_PROGRESS);
        related.setDescription("Deployment checklist");
        tasks.save(related);
        Task exact = createTask("Release_100%", TaskStatus.YET_TO_START);
        Task newer = createTask("ReleaseX1000", TaskStatus.YET_TO_START);
        Task archived = createTask("Release_100%", TaskStatus.YET_TO_START);
        archived.setArchived(true);
        tasks.save(archived);

        var attachment = new Attachment();
        attachment.setTaskId(related.getId());
        attachment.setOriginalName("Release_100%.pdf");
        attachment.setStoredName("search-fixture.pdf");
        attachment.setContentType("application/pdf");
        attachments.save(attachment);

        var link = new ReferenceLink();
        link.setTaskId(related.getId());
        link.setLabel("Runbook");
        link.setUrl("https://example.com/release");
        links.save(link);

        var update = new ProgressUpdate();
        update.setTask(related);
        update.setDescription("Confirmed cutover");
        update.setReminder("Check the monitoring dashboard");
        update.setRecordedAt(LocalDateTime.now().plusSeconds(1));
        updates.save(update);

        assertThat(searchTaskIds("release_100%")).containsExactly(exact.getId(), related.getId());
        var recentActivity = mvc.perform(get("/tasks").param("query", "release").param("sort", "activity"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("sort", "activity"))
                .andReturn();
        var activityMatches = (List<?>) recentActivity.getModelAndView().getModel().get("tasks");
        assertThat(activityMatches.stream().map(Task.class::cast).map(Task::getId).toList())
                .containsExactly(related.getId(), newer.getId(), exact.getId());

        var newestFirst = mvc.perform(get("/tasks").param("query", "release").param("sort", "recent"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("sort", "recent"))
                .andReturn();
        var matches = (List<?>) newestFirst.getModelAndView().getModel().get("tasks");
        assertThat(matches.stream().map(Task.class::cast).map(Task::getId).toList())
                .containsExactly(newer.getId(), exact.getId(), related.getId());
        for (String query : List.of("attachment:RELEASE_100%", "link:runbook", "https://example.com/release",
                "notes:cutover", "monitoring dashboard", "description:checklist")) {
            assertThat(searchTaskIds(query)).as(query).containsExactly(related.getId());
        }
        mvc.perform(get("/tasks/suggestions").param("query", "RELEASE_100%").param("field", "attachment"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value(related.getName()))
                .andExpect(jsonPath("$[0].url").value("/tasks/" + related.getId()))
                .andExpect(jsonPath("$[0].evidence.field").value("Attachment"))
                .andExpect(jsonPath("$[0].evidence.text.match").value("Release_100%"))
                .andExpect(jsonPath("$[0].evidence.text.after").value(".pdf"));
        mvc.perform(get("/tasks/suggestions").param("query", "release_100%").param("field", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].evidence.title").value(true))
                .andExpect(jsonPath("$[0].evidence.text.match").value("Release_100%"))
                .andExpect(jsonPath("$[1].evidence.field").value("Attachment"));
        mvc.perform(get("/tasks/suggestions").param("query", "cutover").param("field", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].evidence.field").value("Progress update"))
                .andExpect(jsonPath("$[0].evidence.text.before").value("Confirmed "))
                .andExpect(jsonPath("$[0].evidence.text.match").value("cutover"));
        mvc.perform(get("/tasks/suggestions").param("query", "example.com").param("field", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].evidence.field").value("Link URL"))
                .andExpect(jsonPath("$[0].evidence.text.match").value("example.com"));
        mvc.perform(get("/tasks/suggestions").param("query", "r").param("field", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get("/tasks/suggestions").param("query", " "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/tasks").param("query", "runbook").param("field", "notes"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("resultCount", 0));
        mvc.perform(get("/tasks/search-preview").param("query", "release").param("field", "attachment"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.all").value(3))
                .andExpect(jsonPath("$.counts.tasks").value(2))
                .andExpect(jsonPath("$.counts.notes").value(0))
                .andExpect(jsonPath("$.counts.attachment").value(1))
                .andExpect(jsonPath("$.counts.link").value(1))
                .andExpect(jsonPath("$.matches.length()").value(1))
                .andExpect(jsonPath("$.matches[0].name").value(related.getName()))
                .andExpect(jsonPath("$.matches[0].status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.matches[0].evidence.text.match").value("Release"));
        mvc.perform(get("/tasks/search-preview").param("query", "cutover").param("field", "notes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.notes").value(1))
                .andExpect(jsonPath("$.matches[0].evidence.field").value("Progress update"));
        assertThat(searchTaskIds("notes:runbook")).isEmpty();
        assertThat(searchTaskIds("name:")).isEmpty();
        assertThat(searchTaskIds("category:work")).contains(exact.getId(), related.getId())
                .doesNotContain(archived.getId());
    }

    @Test
    void workspaceSearchPreviewKeepsAttachmentsAndLinksWhenTaskTitlesFillThePreview() throws Exception {
        for (int index = 1; index <= 6; index++) {
            createTask("Handoff " + index, TaskStatus.YET_TO_START);
        }
        Task related = createTask("Review delivery", TaskStatus.IN_PROGRESS);
        var attachment = new Attachment();
        attachment.setTaskId(related.getId());
        attachment.setOriginalName("Handoff.pdf");
        attachment.setStoredName("handoff-preview.pdf");
        attachment.setContentType("application/pdf");
        attachments.save(attachment);

        var link = new ReferenceLink();
        link.setTaskId(related.getId());
        link.setLabel("Handoff guide");
        link.setUrl("https://example.com/handoff");
        links.save(link);

        mvc.perform(get("/tasks/search-preview").param("query", "handoff").param("field", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches.length()").value(6))
                .andExpect(jsonPath("$.matches[0].evidence.title").value(true))
                .andExpect(jsonPath("$.counts.all").value(7))
                .andExpect(jsonPath("$.attachments.length()").value(1))
                .andExpect(jsonPath("$.attachments[0].url").value("/tasks/" + related.getId()))
                .andExpect(jsonPath("$.attachments[0].evidence.field").value("Attachment"))
                .andExpect(jsonPath("$.attachments[0].evidence.text.after").value(".pdf"))
                .andExpect(jsonPath("$.links.length()").value(1))
                .andExpect(jsonPath("$.links[0].url").value("/tasks/" + related.getId()))
                .andExpect(jsonPath("$.links[0].evidence.field").value("Link title"))
                .andExpect(jsonPath("$.links[0].evidence.text.after").value(" guide"));

        for (int index = 1; index <= 3; index++) {
            Task another = createTask("Review delivery " + index, TaskStatus.YET_TO_START);
            var file = new Attachment();
            file.setTaskId(another.getId());
            file.setOriginalName("Handoff-" + index + ".pdf");
            file.setStoredName("handoff-" + index + ".pdf");
            file.setContentType("application/pdf");
            attachments.save(file);

            var reference = new ReferenceLink();
            reference.setTaskId(another.getId());
            reference.setLabel("Handoff guide " + index);
            reference.setUrl("https://example.com/handoff/" + index);
            links.save(reference);
        }

        mvc.perform(get("/tasks/search-preview").param("query", "handoff"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches.length()").value(6))
                .andExpect(jsonPath("$.attachments.length()").value(3))
                .andExpect(jsonPath("$.links.length()").value(3))
                .andExpect(jsonPath("$.hasMore").value(true));
        mvc.perform(get("/tasks/search-preview").param("query", "handoff").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches.length()").value(4))
                .andExpect(jsonPath("$.attachments.length()").value(1))
                .andExpect(jsonPath("$.attachments[0].url").value("/tasks/" + related.getId()))
                .andExpect(jsonPath("$.links.length()").value(1))
                .andExpect(jsonPath("$.links[0].url").value("/tasks/" + related.getId()))
                .andExpect(jsonPath("$.hasMore").value(false));
        mvc.perform(get("/tasks/search-preview").param("query", "handoff").param("page", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void taskDetailUnifiesLinkAndWorkSessionModalsWithPreFilledTimerNote() throws Exception {
        Task task = createTask("Modal Unification Task", TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(LocalDateTime.now().minusMinutes(5));
        task.setTimerSessionNote("Drafting test scenarios");
        task = tasks.save(task);

        ReferenceLink link = attachmentService.addLink(task.getId(), "Design Spec", "https://example.com/spec");
        TaskTimeLog log = new TaskTimeLog(task, LocalDateTime.now().minusHours(2), LocalDateTime.now().minusHours(1), 3600L, "Deep work");
        timeLogs.save(log);

        String html = mvc.perform(get("/tasks/" + task.getId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("id=\"taskLinkModal\"")
                .contains("class=\"supporting-files-badge progress-badge-details\"")
                .doesNotContain("class=\"supporting-files-badge progress-badge-reminder\"")
                .contains("class=\"supporting-files-badge progress-badge-date\"")
                .contains("class=\"supporting-files-badge progress-badge-files\"")
                .contains("class=\"supporting-files-badge progress-badge-links\"")
                .contains("id=\"taskResourceAddLink\"")
                .contains("data-bs-target=\"#taskLinkModal\"")
                .contains("data-mode=\"create\"")
                .contains("data-mode=\"edit\"")
                .contains("data-label=\"Design Spec\"")
                .contains("data-url=\"https://example.com/spec\"")
                .contains("data-session-note=\"Drafting test scenarios\"")
                .contains("data-bs-target=\"#workSessionModal\"")
                .contains("data-note=\"Deep work\"")
                .doesNotContain("id=\"taskLinkComposer\"")
                .doesNotContain("id=\"editLinkModal\"")
                .doesNotContain("id=\"stopTimerModal\"")
                .doesNotContain("id=\"editSessionModal\"");
    }

    @Test
    void taskEditPreFillsArchivedCategoryAndEditsSavedLinks() throws Exception {
        Category archivedCat = new Category();
        archivedCat.setName("Legacy Work");
        archivedCat.setColor("#64748B");
        archivedCat.setArchived(true);
        archivedCat = categories.save(archivedCat);

        Task task = new Task();
        task.setName("Maintain legacy flow");
        task.setDescription("Existing description");
        task.setCategory(archivedCat);
        task.setPlannedDate(LocalDate.now());
        task.setDeadline(LocalDate.now().plusDays(2));
        task.setPriority(Priority.HIGH);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task = tasks.save(task);

        ReferenceLink savedLink = attachmentService.addLink(task.getId(), "Old Label", "https://example.com/old");

        String editHtml = mvc.perform(get("/tasks/" + task.getId() + "/edit"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(editHtml).contains("Legacy Work (archived)")
                .contains("name=\"existingLinkUrl." + savedLink.getId() + "\"")
                .contains("value=\"https://example.com/old\"")
                .contains("name=\"existingLinkLabel." + savedLink.getId() + "\"")
                .contains("value=\"Old Label\"")
                .contains("id=\"createCategoryModal\"")
                .contains("class=\"category-icon-picker\"")
                .contains("class=\"category-swatches\"");

        mvc.perform(post("/tasks/save")
                        .param("id", task.getId().toString())
                        .param("name", "Maintain legacy flow")
                        .param("description", "Updated description")
                        .param("categoryId", archivedCat.getId().toString())
                        .param("plannedDate", task.getPlannedDate().toString())
                        .param("deadline", task.getDeadline().toString())
                        .param("priority", Priority.HIGH.name())
                        .param("status", TaskStatus.IN_PROGRESS.name())
                        .param("existingLinkUrl." + savedLink.getId(), "https://example.com/updated")
                        .param("existingLinkLabel." + savedLink.getId(), "Updated Label"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        ReferenceLink updatedLink = links.findById(savedLink.getId()).orElseThrow();
        assertThat(updatedLink.getUrl()).isEqualTo("https://example.com/updated");
        assertThat(updatedLink.getLabel()).isEqualTo("Updated Label");
    }

    @Test
    void completedTaskNotesStayInTheRightPanelAndCanBeEditedThere() throws Exception {
        Task task = createTask("Release Notes", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .param("status", "COMPLETED").param("completionNote", "Initial sign-off"))
                .andExpect(status().is3xxRedirection());

        mvc.perform(post("/tasks/save")
                        .param("id", task.getId().toString())
                        .param("name", "Release Notes")
                        .param("description", "Test task")
                        .param("categoryId", category.getId().toString())
                        .param("plannedDate", task.getPlannedDate().toString())
                        .param("deadline", task.getDeadline().toString())
                        .param("priority", Priority.MEDIUM.name())
                        .param("status", TaskStatus.COMPLETED.name())
                        .param("completionNote", "Updated completion summary"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tasks/" + task.getId()));

        String detailHtml = mvc.perform(get("/tasks/" + task.getId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        var detail = org.jsoup.Jsoup.parse(detailHtml);
        var notes = detail.selectFirst("section[aria-labelledby=taskNotesTitle]");
        assertThat(notes.select("#taskNotesBody .timeline-note-box").text()).isEqualTo("Test task");
        assertThat(notes.select("#completionNoteBody-1 .timeline-note-box").text()).isEqualTo("Updated completion summary");
        assertThat(notes.select("[data-note-fold][aria-expanded=true]").eachAttr("aria-controls"))
                .containsExactly("taskNotesBody", "completionNoteBody-1");
        assertThat(detail.select("#task-progress-timeline").text()).doesNotContain("Updated completion summary");
        assertThat(detail.select("#task-progress-timeline [data-timeline-status=COMPLETED]")).isNotEmpty();

        var edit = detail.selectFirst("section[aria-labelledby=taskNotesTitle] .js-edit-iteration-note");
        mvc.perform(post(edit.attr("data-action")).param("completionNote", "Final sign-off"))
                .andExpect(redirectedUrl("/tasks/" + task.getId() + "?iteration=1#taskNotesTitle"));
        assertThat(tasks.findById(task.getId()).orElseThrow().getCompletionNote()).isEqualTo("Final sign-off");
        assertThat(iterations.findByTaskIdAndIterationNumber(task.getId(), 1).orElseThrow().getCompletionNote())
                .isEqualTo("Final sign-off");
    }

    @Test
    void taskDetailShowsCategoryIconNearTitle() throws Exception {
        category.setIcon("development");
        category.setColor("#7C3AED");
        category = categories.save(category);
        Task task = createTask("Implement API endpoint", TaskStatus.IN_PROGRESS);

        String detailHtml = mvc.perform(get("/tasks/" + task.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "class=\"task-detail-hero-icon\"",
                        "--category-color:#7C3AED",
                        "category-icons.svg#development",
                        "Implement API endpoint")))
                .andReturn().getResponse().getContentAsString();

        assertThat(detailHtml).contains("title=\"" + category.getName() + "\"");
    }

    @Test
    void taskFormAndProgressModalRenderOneByOneLinkComposerWithTickButton() throws Exception {
        String formHtml = mvc.perform(get("/tasks/new"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder(
                        "id=\"taskEditorLinkRows\"",
                        "class=\"btn btn-outline-success confirm-link-btn\"",
                        "icons.svg#check",
                        "id=\"taskEditorAddLink\"",
                        "id=\"taskEditorLinkCards\"",
                        "id=\"taskEditorDraftLinkCard\"",
                        "id=\"progressModalDraftLinks\"",
                        "id=\"progressModalDraftLinkRow\"",
                        "id=\"progressModalLinksContainer\"",
                        "class=\"btn btn-outline-success btn-sm confirm-link-btn\"")))
                .andReturn().getResponse().getContentAsString();

        assertThat(formHtml).contains("progress-draft-link");
    }

    @Test
    void shareAppRoutesAndNavigationAreRemoved() throws Exception {
        String dashboardHtml = mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(dashboardHtml).doesNotContain("sidebar-share");
        assertThat(dashboardHtml).doesNotContain("Share app");
        assertThat(dashboardHtml).doesNotContain("href=\"/share\"");

        String settingsHtml = mvc.perform(get("/settings"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(settingsHtml).doesNotContain("Share Focus app");
        assertThat(settingsHtml).doesNotContain("settingsSharing");
        assertThat(settingsHtml).doesNotContain("settingsShareLinkInput");
        assertThat(settingsHtml).doesNotContain("\"/share\"");
        assertThat(settingsHtml).doesNotContain("\"/download\"");

        mvc.perform(get("/share")).andExpect(status().isNotFound());
        mvc.perform(get("/download")).andExpect(status().isNotFound());
        mvc.perform(get("/download/file/jar")).andExpect(status().isNotFound());
    }

    @Test
    void historyExportMenuShowsOnlyExportIconWhileAnalyticsKeepsDownloadLabel() throws Exception {
        String historyHtml = mvc.perform(get("/history"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(historyHtml)
                .contains("class=\"download-menu download-menu-icon-only\"")
                .contains("aria-label=\"Export\"")
                .contains("title=\"Export\"")
                .contains("icons.svg#download")
                .doesNotContain("download-menu-chevron")
                .doesNotContain("aria-label=\"Feed layout\"")
                .doesNotContain("view=timeline");

        String historyToggle = historyHtml.substring(
                historyHtml.indexOf("class=\"download-menu-toggle\""),
                historyHtml.indexOf("</summary>", historyHtml.indexOf("class=\"download-menu-toggle\"")));
        assertThat(historyToggle).doesNotContain("Download");

        String analyticsHtml = mvc.perform(get("/analytics"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(analyticsHtml)
                .doesNotContain("download-menu-icon-only")
                .contains("download-menu-chevron")
                .contains("Download");
    }

    @Test
    void userCanConfigureUploadLimitOrUnlimitedAndUploadsEnforceIt() throws Exception {
        try {
            String initialSettings = mvc.perform(get("/settings"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(initialSettings)
                    .contains("id=\"uploadLimitSummary\">No limit</dd>")
                    .contains("name=\"workspace-upload-limit\" content=\"-1\"");

            // Invalid limits are rejected without changing the setting
            mvc.perform(post("/settings/upload-limit")
                            .param("mode", "limited")
                            .param("limitValue", "0")
                            .param("limitUnit", "MB"))
                    .andExpect(redirectedUrl("/settings#application"))
                    .andExpect(flash().attributeExists("error"));
            assertThat(attachmentService.maxUploadBytes()).isEqualTo(-1L);

            // Set a 1 KB per-file upload limit
            mvc.perform(post("/settings/upload-limit")
                            .param("mode", "limited")
                            .param("limitValue", "1")
                            .param("limitUnit", "KB"))
                    .andExpect(redirectedUrl("/settings#application"))
                    .andExpect(flash().attribute("success", "Upload limit set to 1 KB per file."));
            assertThat(attachmentService.maxUploadBytes()).isEqualTo(1024L);

            String limitedSettings = mvc.perform(get("/settings"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(limitedSettings)
                    .contains("id=\"uploadLimitSummary\">1 KB per file</dd>")
                    .contains("name=\"workspace-upload-limit\" content=\"1024\"")
                    .contains("value=\"1\"");

            Task task = createTask("Upload limit target", TaskStatus.IN_PROGRESS);
            byte[] overLimitBytes = new byte[1500];
            byte[] withinLimitBytes = new byte[512];
            var oversizedFile = new MockMultipartFile("files", "too-big.bin", "application/octet-stream", overLimitBytes);
            var validFile = new MockMultipartFile("files", "small.txt", "text/plain", withinLimitBytes);

            // Direct task attachment upload rejects oversized file (AJAX & HTML)
            mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(oversizedFile)
                            .header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error").value("File \"too-big.bin\" exceeds the 1 KB upload limit."));
            assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(task.getId())).isEmpty();

            // Progress update rejects oversized file without mutating status or adding progress
            mvc.perform(multipart("/tasks/{id}/progress", task.getId()).file(oversizedFile)
                            .param("status", "COMPLETED")
                            .param("description", "Attempt with huge file")
                            .header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error").value("File \"too-big.bin\" exceeds the 1 KB upload limit."));
            assertThat(tasks.findById(task.getId()).orElseThrow().getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
            assertThat(updates.findByTaskIdOrderByRecordedAtDesc(task.getId())).isEmpty();

            // Task creation rejects oversized file before saving task
            long countBefore = tasks.count();
            mvc.perform(multipart("/tasks/save")
                            .file(new MockMultipartFile("attachments", "too-big.bin", "application/octet-stream", overLimitBytes))
                            .param("name", "Should not save")
                            .param("categoryId", category.getId().toString())
                            .param("plannedDate", LocalDate.now().toString())
                            .param("priority", "MEDIUM"))
                    .andExpect(status().isOk());
            assertThat(tasks.count()).isEqualTo(countBefore);

            // Files within the 1 KB limit succeed
            mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(validFile)
                            .header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
            assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(task.getId())).hasSize(1);

            // Switch back to unlimited and verify previously rejected file now uploads
            mvc.perform(post("/settings/upload-limit").param("mode", "unlimited"))
                    .andExpect(redirectedUrl("/settings#application"))
                    .andExpect(flash().attribute("success", "Upload limit set to unlimited (no limit)."));
            assertThat(attachmentService.maxUploadBytes()).isEqualTo(-1L);

            mvc.perform(multipart("/tasks/{id}/attachments", task.getId()).file(oversizedFile)
                            .header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
            assertThat(attachments.findByTaskIdOrderByCreatedAtDesc(task.getId())).hasSize(2);
        } finally {
            jdbc.update("update workspace_settings set max_upload_bytes = -1 where id = 1");
        }
    }

    @Test
    void leaveWorkDayUpdatesRenderSvgCardsAndRedirectLinks() throws Exception {
        Task liveTask = createTask("Custom ADMX import recovery", TaskStatus.COMPLETED);
        Task trashedTask = createTask("Add Crawler to Custom ADMX", TaskStatus.YET_TO_START);
        Long trashedId = trashedTask.getId();
        mvc.perform(post("/tasks/{id}/delete", trashedId)).andExpect(status().is3xxRedirection());

        LocalDate date = LocalDate.of(2026, 12, 11);
        jdbc.update("delete from task_activity where occurred_at >= ? and occurred_at < ?",
                date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        String insert = """
                insert into task_activity (task_id, task_name, category_id, category_name, category_color,
                                           action, status, previous_status, occurred_at, note)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        jdbc.update(insert, liveTask.getId(), liveTask.getName(), category.getId(), category.getName(),
                category.getColor(), "COMPLETED", "COMPLETED", "IN_PROGRESS", date.atTime(16, 0),
                "Added retry for failed Custom ADMX uploads.");
        jdbc.update(insert, trashedId, trashedTask.getName(), category.getId(), category.getName(),
                category.getColor(), "STATUS_CHANGED", "IN_PROGRESS", "YET_TO_START", date.atTime(11, 0),
                "The crawler approach was dropped.");

        var fragment = mvc.perform(get("/leave-work-management/day-updates").param("date", date.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var updates = org.jsoup.Jsoup.parse(fragment);
        var cards = updates.select("ol.task-detail-timeline > li.lw-update-card");
        assertThat(cards).hasSize(2);
        assertThat(cards.get(0).selectFirst(".task-detail-icon svg use").attr("href")).endsWith("#check-circle");
        assertThat(cards.get(0).selectFirst("a.lw-update-redirect").attr("href"))
                .isEqualTo("/tasks/" + liveTask.getId());
        assertThat(cards.get(0).selectFirst("a.lw-update-redirect svg use").attr("href"))
                .endsWith("#external-link");
        assertThat(cards.get(1).selectFirst(".task-detail-icon svg use").attr("href")).endsWith("#arrow");
        assertThat(cards.get(1).selectFirst(".timeline-entry-badge").text()).contains("Yet to start → In progress");
        assertThat(cards.get(1).selectFirst("a.lw-update-redirect").attr("href"))
                .isEqualTo("/trash/" + trashedId);
        assertThat(cards.get(1).selectFirst("a.lw-update-redirect svg use").attr("href"))
                .endsWith("#trash");
    }

    @Test
    void multiIterationViewSyncsCompletionNotesPreservesIterationRedirectsAndIsolatesResources() throws Exception {
        Task task = createTask("Multi iteration view fixes", TaskStatus.IN_PROGRESS);
        Long taskId = task.getId();

        // Complete Iteration 1 via progress modal (creates linked ProgressUpdate + COMPLETED activity)
        mvc.perform(multipart("/tasks/{id}/progress", taskId)
                        .param("status", "COMPLETED")
                        .param("description", "Initial v1 completion"))
                .andExpect(status().is3xxRedirection());

        // Upload an attachment and link in Iteration 1, plus a progress update with an attachment
        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iter1-doc.txt", "text/plain", "v1".getBytes())))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/links", taskId)
                        .param("label", "Iter 1 Docs")
                        .param("url", "https://example.com/v1"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(multipart("/tasks/{id}/progress", taskId)
                        .file(new MockMultipartFile("files", "progress-v1.txt", "text/plain", "pv1".getBytes()))
                        .param("description", "Progress note v1"))
                .andExpect(status().is3xxRedirection());

        // Start Iteration 2
        mvc.perform(post("/tasks/{id}/rework", taskId)
                        .param("notes", "Iteration 2 notes"))
                .andExpect(redirectedUrl("/tasks/" + taskId));

        // 1. Editing past iteration completion note in right panel syncs TaskActivity & ProgressUpdate
        mvc.perform(post("/tasks/{id}/iterations/1/edit", taskId)
                        .param("completionNote", "Updated v1 completion"))
                .andExpect(redirectedUrl("/tasks/" + taskId + "?iteration=1#taskNotesTitle"));
        var iter1CompletedActivity = activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                .filter(a -> a.getAction() == TaskActivity.Action.COMPLETED)
                .findFirst().orElseThrow();
        assertThat(iter1CompletedActivity.getNote()).isEqualTo("Updated v1 completion");
        assertThat(updates.findById(iter1CompletedActivity.getProgressUpdateId()).orElseThrow().getDescription())
                .isEqualTo("Updated v1 completion");

        // 2. Editing COMPLETED milestone from left timeline syncs back to TaskIteration.completionNote
        mvc.perform(multipart("/tasks/{id}/progress/activity/{activityId}/edit", taskId, iter1CompletedActivity.getId())
                        .param("description", "Timeline edited v1 completion")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk());
        assertThat(iterations.findByTaskIdAndIterationNumber(taskId, 1).orElseThrow().getCompletionNote())
                .isEqualTo("Timeline edited v1 completion");

        // 3. View with ?iteration=1 renders Iteration 1 as its own standalone task view and shows Iteration 2 under Other iterations with redirect
        var viewIter1 = mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var doc = org.jsoup.Jsoup.parse(viewIter1);
        assertThat(doc.selectFirst("#task-progress-timeline .section-caption").text())
                .isEqualTo("Milestones, updates, and work sessions recorded for Iteration 1.");
        assertThat(doc.selectFirst("#task-progress-timeline .task-detail-timeline-iteration").text())
                .isEqualTo("Iteration 1");
        assertThat(doc.selectFirst(".task-detail-hero .status-pill").text()).isEqualTo("Completed");
        assertThat(doc.selectFirst("#goToCurrentIterationBtn").attr("href"))
                .isEqualTo("/tasks/" + taskId + "?iteration=2");
        assertThat(doc.select("[data-past-iteration-banner]")).isEmpty();
        assertThat(doc.selectFirst("section[data-iteration-details=1]")).isNotNull();
        assertThat(doc.selectFirst("#taskAttachmentUploadForm").attr("action"))
                .startsWith("/tasks/" + taskId + "/iterations/1/attachments" + "?").contains("expectedIterationId=");
        assertThat(doc.selectFirst("#taskAttachmentUploadForm").attr("data-redirect-url"))
                .isEqualTo("/tasks/" + taskId + "?iteration=1#taskNotesTitle");
        assertThat(doc.select("section[data-iteration-details=1] .task-iteration-closed-meta")).isEmpty();
        assertThat(doc.selectFirst(".task-detail-hero .status-pill").text()).isEqualTo("Completed");
        assertThat(doc.selectFirst("#otherIterationsSection [data-other-iteration=2] a.other-iteration-redirect").attr("href"))
                .isEqualTo("/tasks/" + taskId + "?iteration=2");

        Long iter1FileId = attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId).get(0).getId();
        Long iter1LinkId = links.findByTaskIdOrderByCreatedAtDesc(taskId).get(0).getId();
        String iter1Return = "/tasks/" + taskId + "?iteration=1#taskNotesTitle";
        String leftReturn = "/tasks/" + taskId + "?iteration=1#collapse-1";

        mvc.perform(post("/tasks/{id}/attachments/{fileId}/rename", taskId, iter1FileId)
                        .param("name", "iter1-renamed")
                        .param("redirectUrl", iter1Return))
                .andExpect(redirectedUrl(iter1Return));
        mvc.perform(post("/tasks/{id}/links/{linkId}/edit", taskId, iter1LinkId)
                        .param("label", "Iter 1 Docs Edited")
                        .param("url", "https://example.com/v1-edited")
                        .param("redirectUrl", iter1Return))
                .andExpect(redirectedUrl(iter1Return));
        mvc.perform(post("/tasks/{id}/links/{linkId}/delete", taskId, iter1LinkId)
                        .param("redirectUrl", iter1Return))
                .andExpect(redirectedUrl(iter1Return));

        // 4. Deleting a progress update with MOVE preserves its iteration (1) even after Iteration 2 started
        var iter1Progress = updates.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, 1).stream()
                .filter(u -> "Progress note v1".equals(u.getDescription()))
                .findFirst().orElseThrow();
        mvc.perform(post("/tasks/{id}/progress/{progressId}/delete", taskId, iter1Progress.getId())
                        .param("resourceDisposition", "MOVE")
                        .param("redirectUrl", leftReturn))
                .andExpect(redirectedUrl(leftReturn));
        var movedDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(movedDoc.select("section[data-iteration-details=1] .attachment-filename").eachText())
                .containsExactlyInAnyOrder("iter1-renamed.txt", "progress-v1.txt");
        var movedIter2Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "2")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(movedIter2Doc.select("section[data-iteration-details=2] .attachment-filename")).isEmpty();

        // 5. Backdated Iteration 2 start does not let deleteIteration(2) delete Iteration 1 files
        TaskIteration iter2 = iterations.findByTaskIdAndIterationNumber(taskId, 2).orElseThrow();
        iter2.setStartedAt(iter2.getStartedAt().minusDays(2));
        iterations.save(iter2);
        mvc.perform(post("/tasks/{id}/iterations/2/delete", taskId))
                .andExpect(status().is3xxRedirection());
        assertThat(attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId))
                .extracting(Attachment::getOriginalName)
                .containsExactlyInAnyOrder("iter1-renamed.txt", "progress-v1.txt");

        // 6. Reworking an IN_PROGRESS task does not fabricate a fake COMPLETED milestone on Iteration 1
        Task unfinished = createTask("Unfinished rework", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/rework", unfinished.getId())
                        .param("notes", "Restarted cleanly"))
                .andExpect(redirectedUrl("/tasks/" + unfinished.getId()));
        var unfinishedIter1 = iterations.findByTaskIdAndIterationNumber(unfinished.getId(), 1).orElseThrow();
        assertThat(unfinishedIter1.getCompletedAt()).isNull();
        var unfinishedDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", unfinished.getId())).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(unfinishedDoc.selectFirst("#otherIterationsSection [data-other-iteration=1]").text())
                .contains("Closed without completion");
        assertThat(unfinishedDoc.selectFirst("#otherIterationsSection [data-other-iteration=1] a.other-iteration-redirect").attr("href"))
                .isEqualTo("/tasks/" + unfinished.getId() + "?iteration=1");
        var unfinishedIter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", unfinished.getId()).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(unfinishedIter1Doc.select("#task-progress-timeline [data-timeline-status=COMPLETED]")).isEmpty();
        assertThat(unfinishedIter1Doc.selectFirst(".task-detail-hero .status-pill").text())
                .isEqualTo("Closed without completion");
        assertThat(unfinishedIter1Doc.select("section[data-iteration-details=1] .task-iteration-closed-meta")).isEmpty();
    }

    @Test
    void taskLifecycleGapsUseCaseFixesWorkEndToEnd() throws Exception {
        // 1. Unfinished reworked iteration renders as BLOCKED in task list & status counts (not COMPLETED)
        Task unfinished = createTask("Interrupted Iteration Task", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/rework", unfinished.getId())
                        .param("notes", "Restarted second round"))
                .andExpect(status().is3xxRedirection());
        var listDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks").param("query", "Interrupted Iteration Task").param("status", "BLOCKED"))
                        .andExpect(status().isOk())
                        .andExpect(model().attribute("resultCount", 1))
                        .andReturn().getResponse().getContentAsString());
        assertThat(listDoc.select("tr[data-past-iteration=1] .status-pill").text()).isEqualTo("Blocked");

        // 2. Search archived list shows archived count & preserved filter clear link, and detail shows Archived banner & uncompleted past iteration badge
        mvc.perform(post("/tasks/{id}/archive", unfinished.getId())).andExpect(status().is3xxRedirection());
        var archivedListDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks").param("archived", "true").param("query", "Interrupted Iteration Task"))
                        .andExpect(status().isOk())
                        .andExpect(model().attribute("resultCount", 2))
                        .andExpect(model().attribute("archivedCount", 1L))
                        .andReturn().getResponse().getContentAsString());
        assertThat(archivedListDoc.selectFirst("[data-task-count=ARCHIVED]").text()).isEqualTo("1");
        assertThat(archivedListDoc.selectFirst("#clearTasksFiltersBtn").attr("href")).contains("archived=true");
        var archivedDetailDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", unfinished.getId())).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(archivedDetailDoc.text()).contains("Archived task", "Unarchive task");
        assertThat(archivedDetailDoc.selectFirst("#otherIterationsSection [data-other-iteration=1]").text())
                .contains("Closed without completion");
        var archivedIter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", unfinished.getId()).param("iteration", "1")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(archivedIter1Doc.selectFirst(".task-detail-hero .status-pill").text())
                .isEqualTo("Closed without completion");
        assertThat(archivedIter1Doc.select("section[data-iteration-details=1] .task-iteration-closed-meta")).isEmpty();
        mvc.perform(post("/tasks/{id}/unarchive", unfinished.getId())).andExpect(status().is3xxRedirection());
        assertThat(tasks.findById(unfinished.getId()).orElseThrow().isArchived()).isFalse();

        // 3. Long URL (>120 chars) with blank label succeeds on status completion & progress update (falls back to host)
        String longUrl = "https://example.com/very/long/path/that/exceeds/one/hundred/and/twenty/characters/to/verify/blank/label/fallback/handling?param=1234567890";
        Task linkTask = createTask("Long URL link task", TaskStatus.IN_PROGRESS);
        mvc.perform(post("/tasks/{id}/progress", linkTask.getId())
                        .param("description", "Added progress with long link")
                        .param("linkUrls", longUrl)
                        .param("linkLabels", "")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        mvc.perform(post("/tasks/{id}/status", linkTask.getId())
                        .param("status", "COMPLETED")
                        .param("completionNote", "Done with long URL")
                        .param("linkUrl", longUrl)
                        .param("linkLabel", ""))
                .andExpect(status().is3xxRedirection());
        assertThat(links.findByTaskIdOrderByCreatedAtDesc(linkTask.getId()))
                .allSatisfy(l -> assertThat(l.getLabel()).isEqualTo("example.com"));

        // 4. Edit form isolates current iteration attachments/links and supports REMOVE_COMPLETION without advancing iteration
        mvc.perform(post("/tasks/save")
                        .param("id", linkTask.getId().toString())
                        .param("name", linkTask.getName())
                        .param("description", "Rolled back notes")
                        .param("categoryId", category.getId().toString())
                        .param("plannedDate", linkTask.getPlannedDate().toString())
                        .param("deadline", linkTask.getDeadline().toString())
                        .param("priority", Priority.MEDIUM.name())
                        .param("status", TaskStatus.IN_PROGRESS.name())
                        .param("completionTransition", "REMOVE_COMPLETION"))
                .andExpect(status().is3xxRedirection());
        Task rolledBack = tasks.findById(linkTask.getId()).orElseThrow();
        assertThat(rolledBack.getIteration()).isEqualTo(1);
        assertThat(rolledBack.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(rolledBack.getCompletionNote()).isNull();

        // 5. Attachment & link endpoints reject nonexistent task IDs cleanly
        mvc.perform(multipart("/tasks/99999999/attachments")
                        .file(new MockMultipartFile("files", "ghost.txt", "text/plain", "x".getBytes())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/tasks/99999999/links")
                        .param("label", "Ghost")
                        .param("url", "https://example.com"))
                .andExpect(status().isNotFound());

        // 6. Empty notes display "Add notes" inside .task-resource-group container with SVG icon and hidden empty body
        Task blankNotesTask = createTask("Task without notes", TaskStatus.YET_TO_START);
        blankNotesTask.setDescription(null);
        blankNotesTask = tasks.save(blankNotesTask);
        var blankNotesDoc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", blankNotesTask.getId())).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        var notesSection = blankNotesDoc.selectFirst("section[aria-labelledby=currentIterationNotesTitle] .task-resource-group");
        assertThat(notesSection).isNotNull();
        assertThat(notesSection.selectFirst(".task-resource-symbol svg")).isNotNull();
        assertThat(notesSection.selectFirst("#taskNotesToggle").text()).isEqualTo("Add notes");
        assertThat(notesSection.selectFirst("#taskNotesToggle svg use").attr("href")).endsWith("#plus");
        assertThat(notesSection.selectFirst("#taskNotesBody").hasAttr("hidden")).isTrue();
        assertThat(notesSection.selectFirst("#taskNotesView").text()).isEmpty();
    }

    @Test
    void eachIterationHasUniqueHeroTimerNotesResourcesTimelineAndOtherIterationRedirects() throws Exception {
        Task task = createTask("Standalone Iteration Task", TaskStatus.IN_PROGRESS);
        Long taskId = task.getId();
        LocalDate iter1Planned = LocalDate.of(2026, 11, 1);
        LocalDate iter1Deadline = LocalDate.of(2026, 11, 5);
        LocalDateTime iter1Start = task.getCreatedAt();
        task.setPlannedDate(iter1Planned);
        task.setDeadline(iter1Deadline);
        task.setDescription("Iteration one detailed notes");
        task.setTotalTimeSpentSeconds(900L);
        task = tasks.save(task);
        timeLogs.save(new com.productivity.task.entity.TaskTimeLog(
                task, iter1Start.minusMinutes(20), iter1Start.minusMinutes(5), 900L, "Iter 1 work block"));
        mvc.perform(post("/tasks/{id}/progress", taskId)
                        .param("description", "Iter 1 timeline milestone"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(multipart("/tasks/{id}/attachments", taskId)
                        .file(new MockMultipartFile("files", "iter1-brief.txt", "text/plain", "b1".getBytes())))
                .andExpect(flash().attribute("success", "Attachment uploaded"));
        mvc.perform(post("/tasks/{id}/links", taskId)
                        .param("label", "Iter 1 Spec")
                        .param("url", "https://example.com/iter1"))
                .andExpect(flash().attribute("success", "Reference link added"));
        mvc.perform(post("/tasks/{id}/status", taskId)
                        .param("status", "COMPLETED")
                        .param("completionNote", "Iter 1 finished cleanly"))
                .andExpect(status().is3xxRedirection());

        LocalDate iter2Planned = LocalDate.of(2026, 11, 10);
        LocalDate iter2Deadline = LocalDate.of(2026, 11, 14);
        mvc.perform(multipart("/tasks/{id}/rework", taskId)
                        .file(new MockMultipartFile("files", "iter2-brief.txt", "text/plain", "b2".getBytes()))
                        .param("notes", "Iteration two detailed notes")
                        .param("plannedDate", iter2Planned.toString())
                        .param("deadline", iter2Deadline.toString())
                        .param("linkUrls", "https://example.com/iter2")
                        .param("linkLabels", "Iter 2 Spec"))
                .andExpect(redirectedUrl("/tasks/" + taskId));
        mvc.perform(post("/tasks/{id}/status", taskId)
                        .param("status", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/tasks/{id}/progress", taskId)
                        .param("description", "Iter 2 active timeline update"))
                .andExpect(status().is3xxRedirection());
        Task iter2Task = tasks.findById(taskId).orElseThrow();
        LocalDateTime iter2LogStart = LocalDateTime.now().plusMinutes(1);
        timeLogs.save(new com.productivity.task.entity.TaskTimeLog(
                iter2Task, iter2LogStart, iter2LogStart.plusMinutes(25), 1500L, "Iter 2 deep work"));
        iter2Task.setTotalTimeSpentSeconds(iter2Task.getTotalTimeSpentSeconds() + 1500L);
        tasks.save(iter2Task);

        // Iteration 1 view acts like its own standalone task
        var iter1Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get("/tasks/{id}", taskId).param("iteration", "1"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(iter1Doc.selectFirst(".task-detail-hero .status-pill").text()).isEqualTo("Completed");
        assertThat(iter1Doc.selectFirst(".task-detail-hero .task-detail-iteration").text()).isEqualTo("Iteration 1");
        assertThat(iter1Doc.selectFirst("#task-progress-timeline .task-detail-timeline-iteration").text()).isEqualTo("Iteration 1");
        assertThat(iter1Doc.selectFirst("#timerTotalValue").text()).isEqualTo("00:15:00");
        assertThat(iter1Doc.selectFirst("#timerSessionsCount").text()).isEqualTo("1");
        assertThat(iter1Doc.selectFirst("#formTimerStart")).isNull();
        assertThat(iter1Doc.selectFirst("#taskNotesView").text()).isEqualTo("Iteration one detailed notes");
        assertThat(iter1Doc.selectFirst("section[data-iteration-details=1]").text()).contains("Iter 1 finished cleanly");
        assertThat(iter1Doc.select("section[data-iteration-details=1] .attachment-filename").eachText())
                .containsExactly("iter1-brief.txt", "Iter 1 Spec");
        assertThat(iter1Doc.selectFirst("#task-progress-timeline").text())
                .contains("Iter 1 timeline milestone", "Iter 1 work block")
                .doesNotContain("Iter 2 active timeline update", "Iter 2 deep work");
        assertThat(iter1Doc.selectFirst("#taskShareUrl").attr("value"))
                .isEqualTo("/tasks/" + taskId + "?iteration=1");
        assertThat(iter1Doc.selectFirst("#otherIterationsSection [data-other-iteration=2]").text())
                .contains("Iteration 2", "Current", "In progress", "1 session", "1 file", "1 link");
        String redirectToIter2 = iter1Doc.selectFirst("#otherIterationsSection [data-other-iteration=2] a.other-iteration-redirect").attr("href");
        assertThat(redirectToIter2).isEqualTo("/tasks/" + taskId + "?iteration=2");

        // Follow redirect link to Iteration 2's task view
        var iter2Doc = org.jsoup.Jsoup.parse(
                mvc.perform(get(redirectToIter2))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertThat(iter2Doc.selectFirst(".task-detail-hero .status-pill").text()).isEqualTo("In progress");
        assertThat(iter2Doc.selectFirst(".task-detail-hero .task-detail-iteration").text()).isEqualTo("Iteration 2 (Rework)");
        assertThat(iter2Doc.selectFirst("#task-progress-timeline .task-detail-timeline-iteration").text()).isEqualTo("Iteration 2");
        assertThat(iter2Doc.selectFirst("#timerTotalValue").text()).isEqualTo("00:25:00");
        assertThat(iter2Doc.selectFirst("#timerSessionsCount").text()).isEqualTo("1");
        assertThat(iter2Doc.selectFirst("#formTimerStart button").hasAttr("disabled")).isFalse();
        assertThat(iter2Doc.selectFirst("#taskNotesView").text()).isEqualTo("Iteration two detailed notes");
        assertThat(iter2Doc.select("section[data-iteration-details=2] .attachment-filename").eachText())
                .containsExactly("iter2-brief.txt", "Iter 2 Spec");
        assertThat(iter2Doc.selectFirst("#task-progress-timeline").text())
                .contains("Iter 2 active timeline update", "Iter 2 deep work")
                .doesNotContain("Iter 1 timeline milestone", "Iter 1 work block");
        assertThat(iter2Doc.selectFirst("#otherIterationsSection [data-other-iteration=1]").text())
                .contains("Iteration 1", "Completed", "1 session", "1 file", "1 link");
        assertThat(iter2Doc.selectFirst("#otherIterationsSection [data-other-iteration=1] a.other-iteration-redirect").attr("href"))
                .isEqualTo("/tasks/" + taskId + "?iteration=1");
    }

    private List<Long> searchTaskIds(String query) throws Exception {
        var result = mvc.perform(get("/tasks").param("query", query).param("sort", "relevance"))
                .andExpect(status().isOk())
                .andReturn();
        List<?> matches = (List<?>) result.getModelAndView().getModel().get("tasks");
        return matches.stream().map(Task.class::cast).map(Task::getId).toList();
    }

    private Task createTask(String name, TaskStatus status) {
        Task task = new Task();
        task.setName(name); task.setDescription("Test task"); task.setCategory(category);
        task.setPlannedDate(LocalDate.now()); task.setDeadline(LocalDate.now().plusDays(1));
        task.setPriority(Priority.MEDIUM); task.setStatus(status);
        return tasks.save(task);
    }
}
