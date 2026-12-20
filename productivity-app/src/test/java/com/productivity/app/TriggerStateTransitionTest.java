package com.productivity.app;

import com.productivity.app.security.ExistingWorkspaceFixture;
import com.productivity.category.entity.Category;
import com.productivity.category.repository.CategoryRepository;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskIterationRepository;
import com.productivity.task.repository.TaskRepository;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.h2.api.Trigger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.StringUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.storage.default-location=",
        "spring.datasource.url=jdbc:h2:mem:productivity-trigger-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.seed-demo-data=false",
        "app.storage.root=target/test-storage-trigger",
        "app.security.csrf.enabled=false",
        "app.security.rate-limit.enabled=false"
})
class TriggerStateTransitionTest extends ExistingWorkspaceFixture {

    public static class SimulatedPostgresTrigger implements Trigger {
        private final Map<String, Integer> columns = new HashMap<>();
        private int type;

        @Override
        public void init(Connection conn, String schemaName, String triggerName, String tableName, boolean before, int type) throws SQLException {
            this.type = type;
            try (ResultSet rs = conn.getMetaData().getColumns(null, schemaName, tableName, null)) {
                while (rs.next()) {
                    columns.put(rs.getString("COLUMN_NAME").toLowerCase(), rs.getInt("ORDINAL_POSITION") - 1);
                }
            }
        }

        @Override
        public void fire(Connection conn, Object[] oldRow, Object[] newRow) throws SQLException {
            if (newRow == null) return;
            long taskId = ((Number) newRow[columns.get("id")]).longValue();
            String taskName = (String) newRow[columns.get("name")];
            long categoryId = ((Number) newRow[columns.get("category_id")]).longValue();
            String status = (String) newRow[columns.get("status")];
            Timestamp createdAt = toTimestamp(newRow[columns.get("created_at")]);
            Timestamp updatedAt = toTimestamp(newRow[columns.get("updated_at")]);
            Timestamp completedAt = toTimestamp(newRow[columns.get("completed_at")]);
            String completionNote = (String) newRow[columns.get("completion_note")];

            if ((type & Trigger.INSERT) != 0 && oldRow == null) {
                insertActivity(conn, taskId, taskName, categoryId, "CREATED", status, null, createdAt, null);
                if (completedAt != null) {
                    insertActivity(conn, taskId, taskName, categoryId, "COMPLETED", status, null, completedAt, completionNote);
                }
                return;
            }
            if (oldRow == null) return;
            String oldStatus = (String) oldRow[columns.get("status")];
            if (!Objects.equals(status, oldStatus)) {
                if ("COMPLETED".equals(status)) {
                    insertActivity(conn, taskId, taskName, categoryId, "COMPLETED", status, oldStatus,
                            completedAt != null ? completedAt : updatedAt, completionNote);
                } else {
                    insertActivity(conn, taskId, taskName, categoryId, "STATUS_CHANGED", status, oldStatus,
                            updatedAt, null);
                }
            } else if (!Objects.equals(completionNote, oldRow[columns.get("completion_note")])) {
                insertActivity(conn, taskId, taskName, categoryId, "UPDATED", status, null, updatedAt, null);
            }
        }

        private void insertActivity(Connection conn, long taskId, String taskName, long categoryId,
                                    String action, String status, String previousStatus,
                                    Timestamp occurredAt, String note) throws SQLException {
            String sql = """
                    insert into task_activity (task_id, task_name, category_id, category_name, category_color,
                                               action, status, previous_status, occurred_at, note)
                    select ?, ?, c.id, c.name, c.color, ?, ?, ?, ?, ?
                    from categories c where c.id = ?
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, taskId);
                ps.setString(2, taskName);
                ps.setString(3, action);
                ps.setString(4, status);
                ps.setString(5, previousStatus);
                ps.setTimestamp(6, occurredAt);
                ps.setString(7, note);
                ps.setLong(8, categoryId);
                ps.executeUpdate();
            }
        }

        private static Timestamp toTimestamp(Object value) {
            if (value == null) return null;
            if (value instanceof Timestamp ts) return ts;
            if (value instanceof LocalDateTime ldt) return Timestamp.valueOf(ldt);
            throw new IllegalArgumentException("Unexpected timestamp value: " + value.getClass());
        }
    }

    @Autowired MockMvc mvc;
    @Autowired CategoryRepository categories;
    @Autowired TaskRepository tasks;
    @Autowired TaskActivityRepository activity;
    @Autowired ProgressUpdateRepository updates;
    @Autowired TaskIterationRepository iterations;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext applicationContext;

    private Category category;

    @BeforeEach
    void setup() {
        jdbc.execute("drop trigger if exists task_activity_insert_trigger");
        jdbc.execute("drop trigger if exists task_activity_update_trigger");
        jdbc.update("delete from deleted_tasks");
        updates.deleteAll();
        iterations.deleteAll();
        tasks.deleteAll();
        activity.deleteAllInBatch();
        categories.deleteAll();
        category = new Category();
        category.setName("Work");
        category.setColor("#2563EB");
        category = categories.save(category);
        jdbc.execute("create trigger task_activity_insert_trigger after insert on tasks for each row call \"" + SimulatedPostgresTrigger.class.getName() + "\"");
        jdbc.execute("create trigger task_activity_update_trigger after update on tasks for each row call \"" + SimulatedPostgresTrigger.class.getName() + "\"");
    }

    @AfterEach
    void teardown() {
        jdbc.execute("drop trigger if exists task_activity_insert_trigger");
        jdbc.execute("drop trigger if exists task_activity_update_trigger");
    }

    @Test
    void movingBetweenStatesWithDatabaseTriggerNeverCreatesDuplicateActivitiesOrTimelineCards() throws Exception {
        if (!applicationContext.containsBean("boardController")) return;
        LocalDate today = LocalDate.now();
        mvc.perform(post("/tasks/save")
                        .param("name", "Trigger state transition check")
                        .param("plannedDate", today.toString())
                        .param("status", "YET_TO_START")
                        .param("priority", Priority.MEDIUM.name())
                        .param("categoryId", category.getId().toString()))
                .andExpect(status().is3xxRedirection());

        Task task = tasks.findAll().get(0);
        String date = today.toString();

        // 1. Move YET_TO_START -> IN_PROGRESS from board with a progress note
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "IN_PROGRESS")
                        .param("expectedStatus", "YET_TO_START")
                        .param("date", date)
                        .param("description", "Started implementation")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .extracting(TaskActivity::getAction)
                .containsExactly(Action.STATUS_CHANGED, Action.CREATED);

        // 2. Move IN_PROGRESS -> COMPLETED from board with completion note
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "COMPLETED")
                        .param("expectedStatus", "IN_PROGRESS")
                        .param("date", date)
                        .param("description", "Finished implementation")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .extracting(TaskActivity::getAction)
                .containsExactly(Action.COMPLETED, Action.STATUS_CHANGED, Action.CREATED);

        // 3. Reopen from the board to start a new iteration in YET_TO_START
        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "IN_PROGRESS")
                        .param("expectedStatus", "COMPLETED")
                        .param("date", date)
                        .param("completionTransition", "REOPEN")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("YET_TO_START"));

        // 4. Move YET_TO_START -> BLOCKED via status endpoint
        mvc.perform(post("/tasks/{id}/status", task.getId())
                        .param("status", "BLOCKED")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk());

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .extracting(TaskActivity::getAction)
                .containsExactly(Action.STATUS_CHANGED, Action.STATUS_CHANGED, Action.COMPLETED, Action.STATUS_CHANGED, Action.CREATED);

        // 5. Verify each iteration renders its own transitions cleanly once (no duplicate "Progress update" card)
        String iter2Html = mvc.perform(get("/tasks/{id}", task.getId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(StringUtils.countOccurrencesOf(iter2Html, ">Iteration 2 created<")).isEqualTo(1);
        assertThat(StringUtils.countOccurrencesOf(iter2Html, "data-timeline-card")).isEqualTo(2);
        assertThat(iter2Html).doesNotContain(">Progress update<");

        String iter1Html = mvc.perform(get("/tasks/{id}", task.getId()).param("iteration", "1"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(StringUtils.countOccurrencesOf(iter1Html, "<div data-note-text class=\"timeline-copy timeline-note-box\">Started implementation</div>")).isEqualTo(1);
        assertThat(org.jsoup.Jsoup.parse(iter1Html).select("[data-note-text]").stream()
                .filter(note -> note.ownText().equals("Finished implementation")).toList()).hasSize(1);
        assertThat(StringUtils.countOccurrencesOf(iter1Html, ">Moved to In progress<")).isEqualTo(1);
        assertThat(StringUtils.countOccurrencesOf(iter1Html, "data-timeline-card")).isEqualTo(3);
        assertThat(iter1Html).doesNotContain(">Progress update<");

        // 6. Verify history page shows exact non-duplicate total activity count (5: Created + In progress + Completed + Reopened + Blocked)
        mvc.perform(get("/history"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model().attribute("total", 5));
    }

    @Test
    void removeCompletionRollbackWithDatabaseTriggerLeavesNoStrayStatusChange() throws Exception {
        if (!applicationContext.containsBean("boardController")) return;
        LocalDate today = LocalDate.now();
        mvc.perform(post("/tasks/save")
                        .param("name", "Trigger rollback check")
                        .param("plannedDate", today.toString())
                        .param("status", "YET_TO_START")
                        .param("priority", Priority.MEDIUM.name())
                        .param("categoryId", category.getId().toString()))
                .andExpect(status().is3xxRedirection());

        Task task = tasks.findAll().get(0);
        String date = today.toString();

        mvc.perform(post("/board/tasks/{id}/move", task.getId()).param("status", "IN_PROGRESS"))
                .andExpect(status().isOk());
        mvc.perform(post("/board/tasks/{id}/move", task.getId()).param("status", "COMPLETED")
                        .param("completionNote", "Premature"))
                .andExpect(status().isOk());

        mvc.perform(multipart("/tasks/{id}/progress", task.getId())
                        .param("status", "IN_PROGRESS")
                        .param("expectedStatus", "COMPLETED")
                        .param("date", date)
                        .param("completionTransition", "REMOVE_COMPLETION")
                        .header("Accept", "application/json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        assertThat(activity.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()))
                .extracting(TaskActivity::getAction)
                .containsExactly(Action.STATUS_CHANGED, Action.CREATED);
    }
}
