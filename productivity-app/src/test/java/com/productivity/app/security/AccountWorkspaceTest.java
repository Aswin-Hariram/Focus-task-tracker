package com.productivity.app.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.core.security.Workspace;
import com.productivity.framework.security.JwtService;
import com.productivity.settingsbackup.service.BackupService;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:accounts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
    "app.storage.root=target/test-account-storage",
    "app.security.rate-limit.enabled=false"
})
@AutoConfigureMockMvc
class AccountWorkspaceTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwtService;
    @Autowired BackupService backups;
    @Autowired com.productivity.task.service.WorkCalendar workCalendar;
    @Autowired ObjectMapper json;

    private record AuthenticatedClient(MockHttpSession session, Cookie jwtCookie, UUID accountId) {}

    private AuthenticatedClient submit(String route, String email) throws Exception {
        return submit(route, email, "Focus User");
    }

    private AuthenticatedClient submit(String route, String email, String fullName) throws Exception {
        var page = mvc.perform(get(route)).andExpect(status().isOk()).andReturn().getRequest();
        var result = mvc.perform(post(route).session((MockHttpSession) page.getSession())
                .param("_csrf", (String) page.getAttribute("_csrf")).param("email", email)
                .param("fullName", fullName).param("password", "Private123").param("confirmPassword", "Private123"))
                .andExpect(redirectedUrl("/")).andReturn();
        Cookie jwtCookie = result.getResponse().getCookie(JwtService.COOKIE_NAME);
        assertThat(jwtCookie).isNotNull();
        assertThat(jwtCookie.isHttpOnly()).isTrue();
        assertThat(jwtCookie.getValue()).isNotBlank();
        assertThat(jwtCookie.getValue().split("\\.")).hasSize(3);

        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session == null || session.getAttribute("focus.account") == null).isTrue();

        JwtService.JwtClaims claims = jwtService.verify(jwtCookie.getValue());
        assertThat(claims).isNotNull();
        return new AuthenticatedClient(session, jwtCookie, claims.accountId());
    }

    @Test
    void taskRevisionTracksStatusAndTimerChangesAcrossLoginsInTheSameWorkspace() throws Exception {
        var writer = submit("/register", "task-sync@example.org");
        var viewer = submit("/login", "task-sync@example.org");
        var other = submit("/register", "other-task-sync@example.org");
        Workspace.enter(writer.accountId());
        try {
            jdbc.update("""
                    insert into categories(id,name,color,created_at,updated_at)
                    values (101,'Shared category','#123456',current_timestamp,current_timestamp)
                    """);
            jdbc.update("""
                    insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at)
                    values (101,'Shared task',current_date,'YET_TO_START','MEDIUM',101,current_timestamp,current_timestamp)
                    """);
        } finally {
            Workspace.leave();
        }

        var page = mvc.perform(get("/tasks").cookie(viewer.jwtCookie())).andExpect(status().isOk()).andReturn();
        String previous = (String) page.getModelAndView().getModel().get("taskRevision");
        assertThat(previous).isNotBlank();
        assertThat(page.getResponse().getContentAsString())
                .contains("<meta name=\"task-revision\" content=\"" + previous + "\"");
        assertThat(taskRevision(viewer)).isEqualTo(previous);
        String otherRevision = taskRevision(other);

        var formPage = mvc.perform(get("/tasks").cookie(writer.jwtCookie())).andExpect(status().isOk()).andReturn().getRequest();
        var session = (MockHttpSession) formPage.getSession();
        String csrf = (String) formPage.getAttribute("_csrf");

        mvc.perform(post("/tasks/101/status").cookie(writer.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("status", "IN_PROGRESS").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
        String updated = taskRevision(viewer);
        assertThat(updated).isNotEqualTo(previous);

        String[] actions = {"start", "pause", "start", "stop"};
        String[] states = {"RUNNING", "PAUSED", "RUNNING", "STOPPED"};
        for (int i = 0; i < actions.length; i++) {
            mvc.perform(post("/tasks/101/timer/" + actions[i]).cookie(writer.jwtCookie()).session(session)
                            .param("_csrf", csrf).accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk());
            mvc.perform(get("/tasks/101/timer/status").cookie(viewer.jwtCookie()).accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.timerStatus").value(states[i]));
            previous = updated;
            updated = taskRevision(viewer);
            assertThat(updated).isNotEqualTo(previous);
        }

        assertThat(taskRevision(other)).isEqualTo(otherRevision);
        mvc.perform(get("/tasks/revision").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
    }

    private String taskRevision(AuthenticatedClient client) throws Exception {
        var response = mvc.perform(get("/tasks/revision").cookie(client.jwtCookie()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse();
        return json.readTree(response.getContentAsString()).required("revision").asText();
    }

    @Test
    void invalidCredentialsAndUnconfirmedPasswordsKeepWorkspaceClosed() throws Exception {
        var page = mvc.perform(get("/login")).andReturn().getRequest();
        var session = (MockHttpSession) page.getSession();
        var token = (String) page.getAttribute("_csrf");
        mvc.perform(post("/register").session(session).param("_csrf", token)
                        .param("email", "invalid@example.org").param("fullName", "Test User")
                        .param("password", "Password123").param("confirmPassword", "Different123"))
                .andExpect(model().attribute("authError", "The passwords must match."));
        mvc.perform(post("/login").session(session).param("_csrf", token)
                        .param("email", "invalid@example.org").param("password", "Password123"))
                .andExpect(model().attribute("authError", "The email or password is incorrect."));
        mvc.perform(get("/settings/data/backup").session(session)).andExpect(redirectedUrl("/login"));
    }

    @Test
    void accountsHaveIndependentWorkspacesAndJwtSessions() throws Exception {
        mvc.perform(get("/")).andExpect(redirectedUrl("/login"));
        var first = submit("/register", "one@example.org");
        var second = submit("/register", "two@example.org");
        UUID id = first.accountId();
        Workspace.enter(id);
        try {
            jdbc.update("insert into categories(name,color,created_at,updated_at) values (?,?,current_timestamp,current_timestamp)", "First account category", "#123456");
        } finally {
            Workspace.leave();
        }

        // Cookie-transported JWT isolates workspaces across accounts
        var firstPage = mvc.perform(get("/tasks").cookie(first.jwtCookie())).andExpect(status().isOk()).andReturn();
        var secondPage = mvc.perform(get("/tasks").cookie(second.jwtCookie())).andExpect(status().isOk()).andReturn();
        assertThat(firstPage.getResponse().getContentAsString())
                .contains("First account category")
                .contains("<meta name=\"workspace\" content=\"" + id + "\">");
        assertThat(secondPage.getResponse().getContentAsString()).doesNotContain("First account category");

        // Authorization: Bearer JWT header is also accepted
        var bearerPage = mvc.perform(get("/tasks")
                        .header("Authorization", "Bearer " + first.jwtCookie().getValue()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(bearerPage.getResponse().getContentAsString()).contains("First account category");

        // Tampered JWT is rejected and clears invalid cookie
        Cookie tampered = new Cookie(JwtService.COOKIE_NAME, first.jwtCookie().getValue() + "tamper");
        var rejected = mvc.perform(get("/tasks").cookie(tampered))
                .andExpect(redirectedUrl("/login"))
                .andReturn();
        assertThat(rejected.getResponse().getCookie(JwtService.COOKIE_NAME).getMaxAge()).isZero();
        mvc.perform(get("/tasks").header("Authorization", "Bearer " + tampered.getValue()))
                .andExpect(status().isUnauthorized());

        // Logout clears JWT cookie and revokes the token so replay is rejected
        var firstCsrfSession = (MockHttpSession) firstPage.getRequest().getSession(false);
        var logoutResult = mvc.perform(post("/logout")
                        .session(firstCsrfSession)
                        .cookie(first.jwtCookie())
                        .param("_csrf", (String) firstPage.getRequest().getAttribute("_csrf")))
                .andExpect(redirectedUrl("/login"))
                .andReturn();
        assertThat(logoutResult.getResponse().getCookie(JwtService.COOKIE_NAME).getMaxAge()).isZero();
        mvc.perform(get("/tasks").cookie(first.jwtCookie())).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/tasks").header("Authorization", "Bearer " + first.jwtCookie().getValue()))
                .andExpect(status().isUnauthorized());

        assertThat(submit("/login", "ONE@example.org").accountId()).isEqualTo(id);
    }

    @Test
    void authPagesWrapInputsSoAutofillPreservesSvgIcons() throws Exception {
        var loginHtml = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(loginHtml).contains("class=\"field email\"", "class=\"field secret\"");
        var registerHtml = mvc.perform(get("/register")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(registerHtml).contains("class=\"field user\"", "class=\"field email\"", "class=\"field secret\"");
        var css = mvc.perform(get("/css/auth.css")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(css).contains(".field::before", ".field.email::before", ".field.user::before", ".field.secret::before",
                "input:-webkit-autofill", "input:autofill");
    }

    @Test
    void authPagesUseBlackBasedDarkThemeAssets() throws Exception {
        var loginHtml = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var registerHtml = mvc.perform(get("/register")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(loginHtml).contains("focus-theme.js", "auth.css?v=", "data-theme-toggle");
        assertThat(registerHtml).contains("focus-theme.js", "auth.css?v=", "data-theme-toggle");

        var css = mvc.perform(get("/css/auth.css")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(css).contains(
                "[data-theme=\"dark\"] body { background: #09090b",
                "[data-theme=\"dark\"] aside",
                "side-banner-dark.svg",
                "[data-theme=\"dark\"] section { background: #141416; border-color: #27272a",
                "[data-theme=\"dark\"] :is(input:not([type=hidden]), select.plain-input) { background: #111113; border-color: #27272a");

        mvc.perform(get("/images/auth/side-banner-dark.svg"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("#000000")));
    }

    @Test
    void dashboardClassifiesCompletedInactiveDaysAndKeepsSavedReasonsEditable() throws Exception {
        var user = submit("/register", "work-calendar@example.org");
        LocalDate today = LocalDate.now();
        LocalDate firstMissed = today.minusDays(2);
        LocalDate yesterday = today.minusDays(1);
        mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("id=\"workReminder\""))));

        var settings = mvc.perform(get("/settings/work-calendar").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getRequest();
        var session = (MockHttpSession) settings.getSession();
        String csrf = (String) settings.getAttribute("_csrf");
        mvc.perform(post("/settings/work-calendar").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("enabled", "true").param("weekdays", today.getDayOfWeek().name())
                        .param("holidays", yesterday.toString()))
                .andExpect(redirectedUrl("/settings/work-calendar"));

        Workspace.enter(user.accountId());
        try {
            jdbc.update("insert into daily_work_log (work_date, active) values (?, true), (?, true)", today.minusDays(3), today);
        } finally {
            Workspace.leave();
        }

        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie()).session(session))
                .andExpect(status().isOk()).andReturn();
        assertThat(page.getResponse().getContentAsString()).contains(
                "id=\"workReminder\"", "No work activity was recorded for 2 days.",
                "value=\"WEEKEND\" selected", "value=\"PUBLIC_HOLIDAY\" selected", "value=\"OFFICE\"");
        assertThat(org.jsoup.Jsoup.parse(page.getResponse().getContentAsString()).select("#workReminder option[value=WORK]"))
                .isEmpty();
        mvc.perform(post("/dashboard/work-calendar/snooze").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("dashboardDate", firstMissed.toString()))
                .andExpect(redirectedUrl("/dashboard?date=" + firstMissed));
        mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("id=\"workReminder\""))));

        Workspace.enter(user.accountId());
        try {
            jdbc.update("update workspace_settings set inactivity_snoozed_on = ?", yesterday);
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/dashboard/work-calendar").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("day", firstMissed.toString(), yesterday.toString())
                        .param("reason", "WEEKEND", "OFFICE")
                        .param("dashboardDate", yesterday.toString()))
                .andExpect(redirectedUrl("/dashboard?date=" + yesterday));
        var saved = mvc.perform(get("/dashboard").cookie(user.jwtCookie()).param("date", yesterday.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(saved).doesNotContain("id=\"workReminder\"").contains("Office");
        Workspace.enter(user.accountId());
        try {
            assertThat(jdbc.queryForObject("select location from daily_work_log where work_date = ?", String.class, yesterday))
                    .isEqualTo("OFFICE");
            assertThat(jdbc.queryForObject("select count(*) from work_activity_dates where work_date = ?", Integer.class, yesterday))
                    .isPositive();
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/settings/work-calendar/reason").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("day", yesterday.toString()).param("reason", "OFFLINE"))
                .andExpect(redirectedUrl("/settings/work-calendar#work-calendar-history"));
        var history = mvc.perform(get("/settings/work-calendar").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(history).contains("Classification history", "value=\"OFFLINE\" selected");

        var preview = mvc.perform(get("/settings/work-calendar/preview").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).contains("data-preview=\"true\"", "2026-12-09", "Apply first to all");
    }

    @Test
    void locationOnlyCheckInStartsTheGapCalendar() throws Exception {
        var user = submit("/register", "location-only-gap@example.org");
        LocalDate twoDaysAgo = LocalDate.now().minusDays(2);
        Workspace.enter(user.accountId());
        try {
            jdbc.update("update workspace_settings set inactivity_reminders = true, minimum_inactive_days = 1 where id = 1");
            jdbc.update("insert into daily_work_log (work_date, location) values (?, 'OFFICE')", twoDaysAgo);
        } finally {
            Workspace.leave();
        }
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var dialog = org.jsoup.Jsoup.parse(page).selectFirst("#workReminder");
        assertThat(dialog).isNotNull();
        assertThat(dialog.select("input[name=day]").eachAttr("value")).containsExactly(twoDaysAgo.plusDays(1).toString());
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reminder.eligible").isBoolean())
                .andExpect(jsonPath("$.nextDay").isNumber());
    }

    @Test
    void topbarCheckInCanRecordLocationBeforeTheFirstWorkActivity() throws Exception {
        var user = submit("/register", "manual-location@example.org");
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn();
        assertThat(page.getResponse().getContentAsString()).contains("data-location-check-in", "Check in");
        var request = page.getRequest();
        var session = (MockHttpSession) request.getSession();
        String csrf = (String) request.getAttribute("_csrf");
        String today = LocalDate.now().toString();

        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.date").value(today));
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("day", today).param("location", "OFFICE").param("note", "HQ"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").value("OFFICE"))
                .andExpect(jsonPath("$.note").value("HQ"));

        Workspace.enter(user.accountId());
        try {
            assertThat(jdbc.queryForObject("select active from daily_work_log", Boolean.class)).isFalse();
        } finally {
            Workspace.leave();
        }
        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());
    }

    @Test
    void topbarCheckInRequiresConfirmationToWorkOnLeaveOrHoliday() throws Exception {
        var user = submit("/register", "weekend-check-in@example.org");
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie())).andReturn().getRequest();
        var session = (MockHttpSession) page.getSession();
        String csrf = (String) page.getAttribute("_csrf");
        LocalDate today = LocalDate.now();
        Workspace.enter(user.accountId());
        try {
            jdbc.update("insert into daily_work_log (work_date, active, activity_revision, reason) values (?, true, 1, 'WEEKEND')",
                    today);
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isOk()).andExpect(jsonPath("$.date").value(today.toString()));
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE"))
                .andExpect(status().isNoContent());
        Workspace.enter(user.accountId());
        try {
            var saved = jdbc.queryForMap("select reason, location from daily_work_log where work_date = ?", today);
            assertThat(saved.get("reason")).isNull();
            assertThat(saved.get("location")).isEqualTo("OFFICE");
            jdbc.update("update daily_work_log set reason = 'LEAVE', location = null where work_date = ?", today);
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("absence classification")));
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workOverrideRequired").value(true));
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE")
                        .param("workOverride", "true"))
                .andExpect(status().isNoContent());

        Workspace.enter(user.accountId());
        try {
            assertThat(workCalendar.calendar(today, today)).doesNotContainKey(today);
            jdbc.update("update daily_work_log set location = null where work_date = ?", today);
            jdbc.update("insert into work_holidays (work_date) values (?)", today);
        } finally {
            Workspace.leave();
        }

        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workOverrideRequired").value(true));
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE")
                        .param("workOverride", "true"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "WFH_TAKEN"))
                .andExpect(status().isNoContent());

        Workspace.enter(user.accountId());
        try {
            assertThat(workCalendar.holidays()).contains(today);
            assertThat(workCalendar.calendar(today, today)).doesNotContainKey(today);
        } finally {
            Workspace.leave();
        }
    }

    @Test
    void skippingWorkLocationPromptsOnlySuppressesTheCurrentDay() throws Exception {
        var user = submit("/register", "disable-location-check-in@example.org");
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie())).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) page.getRequest().getSession();
        String csrf = (String) page.getRequest().getAttribute("_csrf");
        LocalDate today = LocalDate.now();
        LocalDate tomorrow = today.plusDays(1);
        Workspace.enter(user.accountId());
        try {
            jdbc.update("""
                    insert into daily_work_log (work_date, active, reason, activity_revision, remind_on_task_update)
                    values (?, true, 'WEEKEND', 1, true), (?, true, null, 1, false)
                    """, today, tomorrow);
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/work-log/check-in/disable").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());
        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("afterTaskUpdate", "true"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").doesNotExist());

        Workspace.enter(user.accountId());
        try {
            assertThat(jdbc.queryForObject("select work_check_in from workspace_settings where id = 1", Boolean.class)).isTrue();
            assertThat(jdbc.queryForMap("select * from daily_work_log where work_date = ?", today))
                    .containsEntry("reason", "WEEKEND").containsEntry("location", null)
                    .containsEntry("remind_on_task_update", true);
            jdbc.update("update daily_work_log set activity_revision = activity_revision + 1 where work_date = ?", today);
            assertThat(workCalendar.claimCheckIn(today, false)).isFalse();
            assertThat(workCalendar.claimCheckIn(tomorrow, true)).isTrue();
        } finally {
            Workspace.leave();
        }
    }

    @Test
    void dailyWorkLocationClaimsOncePerActivityAndCanBeEdited() throws Exception {
        var user = submit("/register", "location-check-in@example.org");
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn();
        var request = page.getRequest();
        var session = (MockHttpSession) request.getSession();
        String csrf = (String) request.getAttribute("_csrf");
        LocalDate today = LocalDate.now();

        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());

        Workspace.enter(user.accountId());
        try {
            jdbc.update("insert into daily_work_log (work_date, active, activity_revision) values (?, true, 1)", today);
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isOk()).andExpect(jsonPath("$.date").value(today.toString()));
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").doesNotExist());
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());

        Workspace.enter(user.accountId());
        try {
            jdbc.update("update daily_work_log set activity_revision = 2 where work_date = ?", today);
        } finally {
            Workspace.leave();
        }
        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isOk());
        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("afterTaskUpdate", "true"))
                .andExpect(status().isNoContent());

        for (int update = 0; update < 2; update++) {
            mvc.perform(post("/work-log/check-in/defer").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                    .andExpect(status().isNoContent());
            mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                    .andExpect(status().isNoContent());
            mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session)
                            .param("_csrf", csrf).param("afterTaskUpdate", "true"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.date").value(today.toString()));
        }
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("day", today.toString()).param("location", "WFH_OFFERED").param("note", "Company arrangement"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());

        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("afterTaskUpdate", "true"))
                .andExpect(status().isNoContent());

        var dashboard = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(dashboard).contains("data-location=\"WFH_OFFERED\"", "Company arrangement", "WFH – Offered")
                .doesNotContain("work-location-header")
                .doesNotContain("work-calendar-marked")
                .doesNotContain("work-calendar-day-label");
        mvc.perform(post("/settings/work-calendar/location").cookie(user.jwtCookie()).session(session).param("_csrf", csrf)
                        .param("day", today.toString()).param("location", "WFH_TAKEN").param("note", "Updated"))
                .andExpect(redirectedUrl("/settings/work-calendar#location-history"));
        var history = mvc.perform(get("/settings/work-calendar").cookie(user.jwtCookie())
                        .param("month", java.time.YearMonth.from(today).toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(history).contains("value=\"WFH_TAKEN\" selected", "Updated");
        var preview = mvc.perform(get("/settings/work-calendar/location-preview").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(preview).contains("data-preview=\"true\"", "Where are you working today?",
                "work-illustration work-reminder-illustration work-location-art-light",
                "work-illustration work-reminder-illustration work-location-art-dark",
                "<svg aria-hidden=\"true\" viewBox=\"0 0 24 24\"><path d=\"M3 22h18M5 22V3h10v19");
    }

    @Test
    void publicHolidaySkipsCheckInClaimAndRejectsSave() throws Exception {
        var user = submit("/register", "holiday-check-in@example.org");
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getRequest();
        var session = (MockHttpSession) page.getSession();
        String csrf = (String) page.getAttribute("_csrf");
        LocalDate today = LocalDate.now();
        Workspace.enter(user.accountId());
        try {
            jdbc.update("insert into work_holidays (work_date) values (?)", today);
            jdbc.update("insert into daily_work_log (work_date, active, activity_revision) values (?, true, 1)", today);
        } finally {
            Workspace.leave();
        }

        mvc.perform(post("/work-log/check-in/claim").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("public holiday")));

        var settingsPage = mvc.perform(get("/settings/work-calendar").cookie(user.jwtCookie())
                        .param("month", java.time.YearMonth.from(today).toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var counts = org.jsoup.Jsoup.parse(settingsPage).select("#work-location-counts div");
        assertThat(counts.stream().map(el -> el.select("dt").text() + "=" + el.select("dd").text()))
                .contains("Office=0", "Holidays=1");
    }

    @Test
    void dailyCheckInReminderShowsGloballyEvenWhenPopupIsDisabled() throws Exception {
        var user = submit("/register", "reminder-check-in@example.org");
        var page = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getRequest();
        var session = (MockHttpSession) page.getSession();
        String csrf = (String) page.getAttribute("_csrf");
        LocalDate today = LocalDate.now();
        String month = java.time.YearMonth.from(today).toString();

        mvc.perform(post("/leave-work-management/settings").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month)
                        .param("checkIn", "false")
                        .param("minimumDays", "1")
                        .param("weekdays", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
                        .param("locations", "OFFICE")
                        .param("reasons", "WEEKEND")
                        .param("reminderTime", "00:00")
                        .param("annual", "24").param("sick", "10").param("casual", "6"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Settings saved."));

        String dashboardDue = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(dashboardDue).contains("data-reminder-time=\"00:00\"", "data-reminder-due=\"true\"");

        String overviewDue = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(overviewDue).contains("Your work location is due for today.");

        mvc.perform(post("/work-log/check-in/defer").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().isNoContent());
        mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month).param("day", today.toString())
                        .param("classification", "OFFICE"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Work log updated."));

        Workspace.enter(user.accountId());
        try {
            assertThat(jdbc.queryForObject("select remind_on_task_update from daily_work_log where work_date = ?",
                    Boolean.class, today)).isFalse();
        } finally {
            Workspace.leave();
        }

        String dashboardDone = mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(dashboardDone).doesNotContain("data-reminder-due=\"true\"");

        String missingPage = mvc.perform(get("/missing-module-route").cookie(user.jwtCookie()))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(missingPage).contains("Page or Record Not Found");
    }

    @Test
    void recentWorkLogListsTheSameUpdatesItCounts() throws Exception {
        var user = submit("/register", "daily-task-updates@example.org");
        LocalDate date = LocalDate.of(2026, 9, 23);
        Workspace.enter(user.accountId());
        try {
            String insert = """
                    insert into task_activity (task_id, task_name, category_id, category_name, category_color,
                                               action, occurred_at, note)
                    values (101, ?, 101, 'Work', '#123456', ?, ?, ?)
                    """;
            jdbc.update(insert, "Review design", "UPDATED", date.atTime(9, 0), "Added accessibility feedback");
            jdbc.update(insert, "Build prototype", "SESSION", date.atTime(11, 0), "Worked on navigation");
            jdbc.update(insert, "Deleted task", "DELETED", date.atTime(12, 0), null);
            jdbc.update(insert, "Next day task", "UPDATED", date.plusDays(1).atStartOfDay(), null);
        } finally {
            Workspace.leave();
        }

        var page = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("month", "2026-09"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var document = org.jsoup.Jsoup.parse(page);
        assertThat(document.select("#daily-work-log [data-updates-date='2026-09-24']")).isEmpty();
        var button = document.selectFirst("#daily-work-log [data-updates-date='2026-09-23']");
        assertThat(button).isNotNull();
        assertThat(button.text()).isEqualTo("1 update");
        var fragment = mvc.perform(get(java.net.URI.create(button.attr("data-day-updates"))).cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var updates = org.jsoup.Jsoup.parse(fragment);
        assertThat(updates.select(".lw-update-title strong").eachText())
                .containsExactly("Build prototype");
        assertThat(updates.select(".lw-update-list li p").eachText())
                .containsExactly("Worked on navigation");
        assertThat(updates.select(".lw-update-card")).hasSize(1);
        assertThat(updates.selectFirst(".task-detail-icon svg use").attr("href")).endsWith("#layers");
    }

    @Test
    void leaveWorkSearchPreviewPaginatesMatchingLogs() throws Exception {
        var user = submit("/register", "leave-search-pagination@example.org");
        Workspace.enter(user.accountId());
        try {
            LocalDate start = LocalDate.of(2026, 12, 1);
            for (int day = 0; day < 9; day++) {
                jdbc.update("insert into daily_work_log (work_date, note) values (?, ?)",
                        start.plusDays(day), "Paginated handoff " + day);
            }
        } finally {
            Workspace.leave();
        }

        mvc.perform(get("/leave-work-management/search-preview").cookie(user.jwtCookie()).param("query", "handoff"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(9))
                .andExpect(jsonPath("$.matches.length()").value(8))
                .andExpect(jsonPath("$.matches[0].name").value("Paginated handoff 8"))
                .andExpect(jsonPath("$.hasMore").value(true));
        mvc.perform(get("/leave-work-management/search-preview").cookie(user.jwtCookie())
                        .param("query", "handoff").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches.length()").value(1))
                .andExpect(jsonPath("$.matches[0].name").value("Paginated handoff 0"))
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    void workLogShowsDashForWeekendLocationsOnly() throws Exception {
        var user = submit("/register", "weekend-work-log@example.org");
        Workspace.enter(user.accountId());
        try {
            jdbc.update("insert into daily_work_log (work_date, reason) values (?, 'WEEKEND'), (?, 'BREAK')",
                    LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 14));
        } finally {
            Workspace.leave();
        }

        var overview = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                        .param("month", "2026-12").param("date", "2026-12-12"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var page = org.jsoup.Jsoup.parse(overview);
        assertThat(page.select(".lw-today-panel dd").eachText()).startsWith("-", "Weekend");
        assertThat(page.select("#lw-recent-entries .lw-log-classification").eachText())
                .containsExactly("Non-working", "-");

        var fragment = mvc.perform(get("/leave-work-management/work-log-panel").cookie(user.jwtCookie())
                        .param("date", "2026-12-13"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(org.jsoup.Jsoup.parseBodyFragment(fragment).select(".lw-today-panel dd").eachText())
                .startsWith("-", "Weekend");
    }

    @Test
    void checkOutRecordsDailyAttendanceOnTheCalendar() throws Exception {
        var user = submit("/register", "checkout@example.org");
        LocalDate today = LocalDate.now();
        var home = mvc.perform(get("/").cookie(user.jwtCookie())).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) home.getRequest().getSession();
        String csrf = (String) home.getRequest().getAttribute("_csrf");

        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE")
                        .param("workOverride", "true"))
                .andExpect(status().isNoContent());
        var checkedIn = mvc.perform(get("/").cookie(user.jwtCookie())).andExpect(status().isOk()).andReturn();
        assertThat(org.jsoup.Jsoup.parse(checkedIn.getResponse().getContentAsString())
                .select("[data-work-check-out]")).hasSize(1);

        Workspace.enter(user.accountId());
        try {
            jdbc.update("update daily_work_log set checked_in_at_ms = ? where work_date = ?",
                    System.currentTimeMillis() - 125 * 60_000L, today);
        } finally {
            Workspace.leave();
        }
        mvc.perform(post("/work-log/check-out").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("success", "Checked out. Your work time was recorded."));
        mvc.perform(post("/work-log/check-out").cookie(user.jwtCookie()).session(session).param("_csrf", csrf))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", "There is no open check-in for today."));

        var result = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                        .param("date", today.toString())).andExpect(status().isOk()).andReturn();
        var overview = org.jsoup.Jsoup.parse(result.getResponse().getContentAsString());
        assertThat(overview.select(".lw-cell[data-day=" + today + "] .lw-attendance-time").text()).isEqualTo("2h 05m");
        assertThat(overview.select("[data-work-check-out]")).isEmpty();
    }

    @Test
    void companyAndOptionalHolidaysAppearInBothCalendars() throws Exception {
        var user = submit("/register", "company-holidays@example.org");
        var settings = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("tab", "settings"))
                .andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) settings.getRequest().getSession();
        String csrf = (String) settings.getRequest().getAttribute("_csrf");
        String entries = "2026-12-29 | Company | Office closure\n2026-12-30 | Optional | Personal observance";
        mvc.perform(post("/leave-work-management/settings").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", "2026-12")
                        .param("minimumDays", "2").param("weekdays", "MONDAY", "TUESDAY", "WEDNESDAY")
                        .param("locations", "OFFICE").param("reasons", "WEEKEND")
                        .param("annual", "12").param("sick", "4").param("casual", "2").param("holidays", entries))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Settings saved."));

        var result = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("month", "2026-12"))
                .andExpect(status().isOk()).andReturn();
        var overview = org.jsoup.Jsoup.parse(result.getResponse().getContentAsString());
        assertThat(overview.select(".lw-cell[data-day=2026-12-29][data-classification=HOLIDAY]").text())
                .contains("Office closure");
        assertThat(overview.select(".lw-cell[data-day=2026-12-30] .lw-optional-holiday").text())
                .isEqualTo("Optional · Personal observance");
        assertThat(overview.select(".lw-cell[data-day=2026-12-25] .lw-holiday-name").text())
                .isEqualTo("Christmas");
        assertThat(overview.select(".lw-cell[title][data-day=2026-12-25], "
                + ".lw-cell[title][data-day=2026-12-29], .lw-cell[title][data-day=2026-12-30]")).isEmpty();

        var requests = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                        .param("tab", "requests").param("month", "2026-12"))
                .andExpect(status().isOk()).andReturn();
        assertThat(org.jsoup.Jsoup.parse(requests.getResponse().getContentAsString())
                .select("template[data-holidays] span").eachText()).contains("2026-12-29").doesNotContain("2026-12-30");

        var dashboard = mvc.perform(get("/").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn();
        assertThat(org.jsoup.Jsoup.parse(dashboard.getResponse().getContentAsString())
                .select("script[data-workspace-holiday-dates]").attr("data-workspace-holiday-dates"))
                .isEqualTo("2026-12-29 ?2026-12-30");
    }

    @Test
    void leaveRequestDecisionsSynchronizeCalendarAndBalance() throws Exception {
        var user = submit("/register", "leave-work@example.org");
        String month = "2026-12";
        String date = "2026-12-22";
        var page = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("month", month))
                .andExpect(status().isOk()).andReturn();
        var overview = org.jsoup.Jsoup.parse(page.getResponse().getContentAsString());
        assertThat(overview.select(".lw-cell")).hasSize(31);
        assertThat(overview.select("#leaveWorkMonthPicker")).hasSize(1);
        assertThat(overview.select(".lw-cell[data-day=2026-12-25][data-classification=HOLIDAY]")).hasSize(1);
        assertThat(overview.select("script[data-holiday-dates]").attr("data-holiday-dates")).contains("2026-12-25");
        String panelHtml = mvc.perform(get("/leave-work-management/work-log-panel")
                        .cookie(user.jwtCookie()).param("date", date))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var panel = org.jsoup.Jsoup.parseBodyFragment(panelHtml);
        assertThat(panel.body().children()).hasSize(1);
        assertThat(panel.selectFirst(".lw-today-panel button[data-day]").attr("data-day")).isEqualTo(date);
        assertThat(overview.selectFirst(".week-month-chip[data-month=9]").attr("href"))
                .contains("month=2026-09", "tab=overview");
        var filteredPage = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                        .param("tab", "requests").param("month", month).param("category", "ANNUAL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var filtered = org.jsoup.Jsoup.parse(filteredPage);
        assertThat(filtered.select(".lw-header #leaveWorkMonthPicker")).isEmpty();
        assertThat(filtered.select("template[data-holidays] span").eachText()).contains("2026-12-25");
        assertThat(filtered.selectFirst(".lw-header .lw-range-filter input[name=category]").val()).isEqualTo("ANNUAL");
        assertThat(filtered.selectFirst(".lw-header .lw-range-filter input[name=from]").val()).isEqualTo("2026-12-01");
        assertThat(filtered.selectFirst(".lw-header .lw-range-filter input[name=to]").val()).isEqualTo("2026-12-31");
        var session = (MockHttpSession) page.getRequest().getSession();
        String csrf = (String) page.getRequest().getAttribute("_csrf");
        var settings = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("tab", "settings"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(settings).contains("Working Days &amp; Holidays");
        assertThat(org.jsoup.Jsoup.parse(settings).select("#lw-holidays").val()).isEmpty();

        mvc.perform(post("/leave-work-management/request").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month).param("kind", "LEAVE").param("category", "ANNUAL")
                        .param("start", date).param("end", date).param("halfDay", "true").param("note", "Family trip"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Request saved."));
        var pending = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                        .param("tab", "requests").param("month", month))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(pending).contains("Pending Requests (1)", "Family trip", "Leave request calendar and travel suitcase", "leave-request-illustration leave-request-art-dark");
        var november = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                        .param("tab", "requests").param("month", "2026-11"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(november).contains("Pending Requests (0)", "Taken Leave Logs (0)").doesNotContain("Family trip");

        Workspace.enter(user.accountId());
        long id;
        try {
            id = jdbc.queryForObject("select id from leave_requests", Long.class);
            assertThat(jdbc.queryForObject("select count(*) from daily_work_log", Long.class)).isZero();
        } finally {
            Workspace.leave();
        }
        for (String decision : new String[] {"LEAVE", "WFH", "DELETE"}) {
            mvc.perform(post("/leave-work-management/decision").cookie(user.jwtCookie()).session(session)
                            .param("_csrf", csrf).param("month", month).param("id", Long.toString(id))
                            .param("decision", decision))
                    .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Request updated."));
            if (decision.equals("LEAVE")) {
                Workspace.enter(user.accountId());
                try {
                    jdbc.update("update leave_requests set category = null where id = ?", id);
                    jdbc.update("update daily_work_log set leave_category = null where leave_request_id = ?", id);
                    jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
                        org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                                new org.springframework.core.io.ClassPathResource(
                                        "db/migration/V33__categorize_legacy_leave_requests.sql"));
                        return null;
                    });
                    assertThat(jdbc.queryForObject("select leave_category from daily_work_log where leave_request_id = ?",
                            String.class, id)).isEqualTo("ANNUAL");
                } finally {
                    Workspace.leave();
                }
            }
            var result = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                            .param("month", month).param("date", date))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var document = org.jsoup.Jsoup.parse(result);
            var cell = document.selectFirst(".lw-cell[data-day='" + date + "']");
            assertThat(cell).isNotNull();
            assertThat(cell.attr("href")).contains("date=" + date);
            assertThat(cell.attr("aria-current")).isEqualTo("date");
            var workLog = document.selectFirst(".lw-today-panel");
            assertThat(workLog.selectFirst("button[data-day]").attr("data-day")).isEqualTo(date);
            assertThat(workLog.select("dd").eachText()).containsExactly(
                    decision.equals("LEAVE") ? "Leave" : decision.equals("WFH") ? "WFH – Taken" : "Unclassified",
                    decision.equals("LEAVE") ? "Leave" : "Working day", "0");
            assertThat(cell.attr("data-classification")).isEqualTo(
                    decision.equals("LEAVE") ? "LEAVE" : decision.equals("WFH") ? "WFH_TAKEN" : "");
            assertThat(document.selectFirst("#leave-balance b").text()).isEqualTo(
                    decision.equals("LEAVE") ? "23.5 days" : "24 days");
            String export = mvc.perform(get("/leave-work-management/export").cookie(user.jwtCookie())
                            .param("from", date).param("to", "2027-01-08"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var report = org.jsoup.Jsoup.parse(export);
            assertThat(report.select(".report-month h1").eachText()).containsExactly("December 2026", "January 2027");
            assertThat(report.select(".report-day.out-of-range")).hasSize(44);
            if (decision.equals("DELETE")) {
                assertThat(report.select(".report-note")).isEmpty();
            } else {
                assertThat(report.select(".report-note").eachText()).containsExactly("Family trip");
                assertThat(report.selectFirst(".report-note").closest("table").previousElementSibling().text())
                        .isEqualTo(decision.equals("LEAVE") ? "Leave" : "WFH Taken");
            }
            var requestPage = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                            .param("tab", "requests").param("month", month))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var requestDocument = org.jsoup.Jsoup.parse(requestPage);
            assertThat(requestDocument.select(".lw-request-metrics .metric-card-value").eachText()).containsExactly(
                    "0", decision.equals("LEAVE") ? "0.5 days" : "0 days",
                    decision.equals("WFH") ? "0.5 days" : "0 days", "0",
                    decision.equals("DELETE") ? "0 days" : "0.5 days");
            var savedLog = requestDocument.selectFirst("#taken-leave-logs #request-" + id);
            if (decision.equals("DELETE")) {
                assertThat(savedLog).isNull();
            } else {
                assertThat(savedLog).isNotNull();
                assertThat(savedLog.selectFirst(".lw-request-type").text()).isEqualTo("Annual Leave");
                assertThat(savedLog.selectFirst("[data-field=outcome]").text())
                        .isEqualTo(decision.equals("LEAVE") ? "Leave" : "Work from Home");
                if (decision.equals("LEAVE")) {
                    var calendar = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                                    .param("month", "2026-12"))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                    var calendarDocument = org.jsoup.Jsoup.parse(calendar);
                    assertThat(calendarDocument.select(".lw-cell[data-day=2026-12-22]").eachAttr("title"))
                            .containsExactly("Annual Leave · Half day · Family trip");
                    assertThat(calendarDocument.select(".lw-cell:not(.LEAVE)[title]")).isEmpty();

                    mvc.perform(get("/leave-work-management/search-preview").cookie(user.jwtCookie())
                                    .param("query", "FAMILY TRIP"))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.matches[?(@.name == 'Family trip')]").isNotEmpty())
                            .andExpect(jsonPath("$.matches[*].url")
                                    .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.endsWith("#request-" + id))));
                    mvc.perform(get("/leave-work-management/search-preview").cookie(user.jwtCookie())
                                    .param("query", "2026-12-22"))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.matches[*].url")
                                    .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.endsWith("#daily-work-log"))));

                    var ranged = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                                    .param("tab", "requests").param("from", "2026-12-22").param("to", "2027-01-08"))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                    var rangeDocument = org.jsoup.Jsoup.parse(ranged);
                    assertThat(rangeDocument.select(".lw-request-metrics .metric-card-value").eachText())
                            .containsExactly("0", "0.5 days", "0 days", "0", "0.5 days");
                    assertThat(rangeDocument.selectFirst("#taken-leave-logs #request-" + id)).isNotNull();
                    assertThat(rangeDocument.selectFirst(".lw-history-filters input[name=from]").val())
                            .isEqualTo("2026-12-22");

                    var workPage = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                                    .param("from", "2026-12-23").param("to", "2027-01-08"))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                    var workDocument = org.jsoup.Jsoup.parse(workPage);
                    assertThat(workDocument.selectFirst(".lw-overview-metrics .LEAVE .metric-card-value").text()).isEqualTo("0");
                    assertThat(workDocument.selectFirst(".lw-cell[data-day=2026-12-22]").hasClass("lw-outside-range")).isTrue();
                    assertThat(workDocument.select("#daily-work-log tbody tr")).isEmpty();

                    var analyticsPage = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie())
                                    .param("tab", "analytics").param("from", "2026-12-22").param("to", "2027-01-08"))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                    var analytics = org.jsoup.Jsoup.parse(analyticsPage);
                    assertThat(analytics.select(".lw-tabs a").eachText())
                            .containsExactly("Overview", "Leave Requests", "Settings");
                    assertThat(analytics.selectFirst(".lw-tabs [aria-current=page]").text()).isEqualTo("Overview");
                    var mainAnalytics = mvc.perform(get("/analytics").cookie(user.jwtCookie()).param("view", "Leave and Work")
                                    .param("period", "custom").param("from", "2026-12-22").param("to", "2027-01-08"))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                    var mainReport = org.jsoup.Jsoup.parse(mainAnalytics);
                    assertThat(mainReport.selectFirst(".analytics-tabs [aria-current=page]").text()).isEqualTo("Leave and Work");
                    assertThat(mainReport.select(".analytics-category-grid")).hasSize(2);
                    assertThat(mainReport.selectFirst(".analytics-category-donut [style*=conic-gradient]")).isNotNull();
                    assertThat(mainReport.select("[data-category-trend] tbody th").eachText())
                            .containsExactly("Dec 2026", "Jan 2027");
                    assertThat(mainReport.select("#analytics-workday-activity, #analytics-leave-outcomes")).isEmpty();

                }
            }
        }
    }

    @Test
    void editingHistoricalWorkLocationRedirectsToTheSelectedDay() throws Exception {
        var user = submit("/register", "leave-work-day-redirect@example.org");
        var page = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getRequest();
        LocalDate day = LocalDate.of(2026, 9, 23);
        var saved = mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie())
                        .session((MockHttpSession) page.getSession()).locale(java.util.Locale.US)
                        .param("_csrf", (String) page.getAttribute("_csrf"))
                        .param("day", day.toString()).param("month", "2026-09")
                        .param("from", "2026-09-01").param("to", "2026-09-30")
                        .param("classification", "WFH_TAKEN").param("note", "Remote work"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("success", "Work log updated."))
                .andReturn();

        mvc.perform(get(java.net.URI.create(saved.getResponse().getRedirectedUrl()))
                        .cookie(user.jwtCookie()).locale(java.util.Locale.US))
                .andExpect(status().isOk())
                .andExpect(model().attribute("workLogDate", day))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Remote work")));
    }

    @Test
    void leaveWorkSettingsAndDayEditsUseTheExistingCheckIn() throws Exception {
        var user = submit("/register", "leave-work-settings@example.org");
        var result = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("tab", "settings"))
                .andExpect(status().isOk()).andReturn();
        var settings = org.jsoup.Jsoup.parse(result.getResponse().getContentAsString());
        assertThat(settings.select(".lw-settings use").eachAttr("href"))
                .isNotEmpty().allMatch(href -> href.startsWith("/images/icons.svg?v=8#"));
        assertThat(settings.select("[data-preview-location] option").eachAttr("data-icon"))
                .isNotEmpty().allMatch(href -> href.startsWith("/images/icons.svg?v=8#"));
        mvc.perform(get("/images/icons.svg?v=8").cookie(user.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("image/svg+xml"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("id=\"leave-plane\"")));
        var page = result.getRequest();
        var session = (MockHttpSession) page.getSession();
        String csrf = (String) page.getAttribute("_csrf");
        LocalDate today = LocalDate.now();
        String month = java.time.YearMonth.from(today).toString();

        mvc.perform(post("/leave-work-management/settings").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month)
                        .param("minimumDays", "2").param("weekdays", today.getDayOfWeek().name())
                        .param("locations", "WFH_OFFERED").param("reasons", "WEEKEND")
                        .param("annual", "12").param("sick", "4").param("casual", "2"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Settings saved."));
        mvc.perform(post("/work-log/check-in").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("day", today.toString()).param("location", "OFFICE"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month).param("day", today.toString())
                        .param("classification", "WFH_OFFERED").param("note", "Team remote day"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Work log updated."));
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").value("WFH_OFFERED"))
                .andExpect(jsonPath("$.note").value("Team remote day"));
        var calendarPage = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn();
        var calendarDocument = org.jsoup.Jsoup.parse(calendarPage.getResponse().getContentAsString());
        assertThat(calendarDocument.select(".lw-cell[data-day=" + today + "]").attr("title")).isEqualTo("Team remote day");
        assertThat(calendarDocument.select("#daily-work-log table").text()).doesNotContain("Team remote day");
        assertThat(calendarDocument.select("#daily-work-log [data-note-text]")).isEmpty();

        mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month).param("day", today.toString()))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("error", "Choose a classification."));
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").value("WFH_OFFERED"));

        mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month).param("day", today.toString()).param("clear", "true"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Work log updated."));
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.location").doesNotExist());

        var overview = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andReturn();
        assertThat(org.jsoup.Jsoup.parse(overview.getResponse().getContentAsString())
                .select("input[name=classification][value=HOLIDAY]")).hasSize(1);
        mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie()).session(session)
                        .param("_csrf", csrf).param("month", month).param("day", today.toString())
                        .param("classification", "HOLIDAY"))
                .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Work log updated."));
        mvc.perform(get("/work-log/check-in").cookie(user.jwtCookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.workOverrideRequired").value(true));

        LocalDate day = LocalDate.of(2025, 12, 8);
        String[] reasons = {"LEAVE", "SICK", "WEEKEND"};
        for (int i = 0; i < reasons.length; i++) {
            mvc.perform(post("/settings/work-calendar/reason").cookie(user.jwtCookie()).session(session)
                            .param("_csrf", csrf).param("day", day.plusDays(i).toString()).param("reason", reasons[i]))
                    .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Reason saved."));
        }
        for (String classification : new String[] {"WFH_OFFERED", "WFH_TAKEN"}) {
            mvc.perform(post("/leave-work-management/day").cookie(user.jwtCookie()).session(session)
                            .param("_csrf", csrf).param("month", "2025-12").param("day", day.plusDays(3).toString())
                            .param("classification", classification))
                    .andExpect(status().is3xxRedirection()).andExpect(flash().attribute("success", "Work log updated."));

            String html = mvc.perform(get("/leave-work-management").cookie(user.jwtCookie()).param("month", "2025-12"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(org.jsoup.Jsoup.parse(html).select("#leave-balance b").eachText())
                    .containsExactly("11 days", "3 days", "2 days");
        }
    }

    @Test
    void dashboardWelcomeTextUsesAuthenticatedUserName() throws Exception {
        var priya = submit("/register", "priya@example.org", "Priya Sharma");
        var alex = submit("/register", "alex@example.org", "Alex Morgan");

        var priyaDashboard = mvc.perform(get("/dashboard").cookie(priya.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("userName", "Priya Sharma"))
                .andReturn();
        assertThat(priyaDashboard.getResponse().getContentAsString())
                .contains(", Priya Sharma! 👋")
                .doesNotContain("Aswin");

        var alexDashboard = mvc.perform(get("/dashboard").cookie(alex.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("userName", "Alex Morgan"))
                .andReturn();
        assertThat(alexDashboard.getResponse().getContentAsString())
                .contains(", Alex Morgan! 👋")
                .doesNotContain("Priya Sharma")
                .doesNotContain("Aswin");

        var signedInAgain = submit("/login", "PRIYA@example.org", "Ignored");
        var loginDashboard = mvc.perform(get("/dashboard").cookie(signedInAgain.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("userName", "Priya Sharma"))
                .andReturn();
        assertThat(loginDashboard.getResponse().getContentAsString())
                .contains(", Priya Sharma! 👋");
    }

    @Test
    void staticAssetsRemainCacheableWhileAuthenticatedPagesStayNoStore() throws Exception {
        var user = submit("/register", "cache@example.org", "Cache User");

        mvc.perform(get("/dashboard").cookie(user.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));

        mvc.perform(get("/images/icons.svg").cookie(user.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Cache-Control"))
                .andExpect(header().doesNotExist("X-RateLimit-Limit"));

        mvc.perform(get("/css/app.css").cookie(user.jwtCookie()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Cache-Control"))
                .andExpect(header().doesNotExist("X-RateLimit-Limit"));
    }

    @Test
    void workspacePreferencesSyncRemoteRestoreAndRestoreAccountFlowWorkAcrossDevices() throws Exception {
        var source = submit("/register", "portable@example.org", "Portable User");
        var settingsPage = mvc.perform(get("/settings").cookie(source.jwtCookie()))
                .andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) settingsPage.getRequest().getSession(false);
        var csrf = (String) settingsPage.getRequest().getAttribute("_csrf");

        // Preferences persist per workspace and render in layout meta tags
        mvc.perform(post("/settings/preferences").session(session).cookie(source.jwtCookie())
                        .param("_csrf", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"themePreference\":\"dark\",\"sidebarCollapsed\":true,\"filterKey\":\"tasks\",\"filterValue\":\"{\\\"status\\\":\\\"TODO\\\"}\"}"))
                .andExpect(status().isNoContent());

        var dashboardHtml = mvc.perform(get("/dashboard").cookie(source.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(dashboardHtml)
                .contains("<meta name=\"workspace-theme\" content=\"dark\">")
                .contains("<meta name=\"workspace-sidebar\" content=\"true\">")
                .contains("workspace-ui-prefs");

        // Remote request to /settings omits local folder field and allows restore without 403
        var remoteSettings = mvc.perform(get("/settings").cookie(source.jwtCookie())
                        .with(req -> {
                            req.setServerName("focus.example.com");
                            req.setRemoteAddr("203.0.113.10");
                            return req;
                        }))
                .andExpect(status().isOk()).andReturn();
        assertThat(remoteSettings.getResponse().getContentAsString())
                .contains("Workspace folder", "workspace-banner")
                .doesNotContain("id=\"workspace-parent\"")
                .doesNotContain("id=\"restoreFolder\"")
                .doesNotContain("id=\"openWorkspaceFolder\"");
        var remoteSession = (MockHttpSession) remoteSettings.getRequest().getSession(false);
        var remoteCsrf = (String) remoteSettings.getRequest().getAttribute("_csrf");

        mvc.perform(post("/settings/storage").session(remoteSession).cookie(source.jwtCookie())
                        .param("_csrf", remoteCsrf).param("folder", "/tmp")
                        .with(req -> {
                            req.setServerName("focus.example.com");
                            req.setRemoteAddr("203.0.113.10");
                            return req;
                        }))
                .andExpect(status().isForbidden());

        mvc.perform(post("/settings/storage/reset").session(remoteSession).cookie(source.jwtCookie())
                        .param("_csrf", remoteCsrf)
                        .with(req -> {
                            req.setServerName("focus.example.com");
                            req.setRemoteAddr("203.0.113.10");
                            return req;
                        }))
                .andExpect(status().isForbidden());

        // Local settings exposes single Workspace folder input, copy, open, edit, restore, and save controls
        String localSettingsHtml = settingsPage.getResponse().getContentAsString();
        assertThat(localSettingsHtml)
                .contains("id=\"workspaceFolderInput\"", "id=\"copyWorkspaceFolder\"",
                        "id=\"openWorkspaceFolder\"", "data-url=\"/settings/storage/open\"",
                        "id=\"editWorkspaceFolder\"", "id=\"restoreWorkspaceFolder\"",
                        "id=\"saveWorkspaceFolder\"", "id=\"backupProgressDialog\"",
                        "backup-progress.css", "backup-progress.js")
                .doesNotContain("id=\"workspace-parent\"");

        // Create a task and move it to Trash so v3 non-account backup preserves Trash too
        Workspace.enter(source.accountId());
        try {
            jdbc.update("insert into categories(id,name,color,created_at,updated_at) values (99,'TrashCat','#2563eb',current_timestamp,current_timestamp)");
            jdbc.update("insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at) values (199,'Trashed Portable Task',current_date,'YET_TO_START','MEDIUM',99,current_timestamp,current_timestamp)");
            backups.deleteTask(199L);
        } finally {
            Workspace.leave();
        }

        // Download backup from source workspace (H2 writes focus-backup.json v3)
        byte[] backupBytes = mvc.perform(get("/settings/data/backup").cookie(source.jwtCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        var backupPart = new MockMultipartFile("backup", "focus-backup.zip", "application/zip", backupBytes);

        // Remote restore without folder succeeds instead of returning 403
        mvc.perform(multipart("/settings/data/restore?_csrf=" + remoteCsrf).file(backupPart)
                        .session(remoteSession).cookie(source.jwtCookie())
                        .with(req -> {
                            req.setServerName("focus.example.com");
                            req.setRemoteAddr("203.0.113.10");
                            return req;
                        }))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/settings"));

        // Unauthenticated /restore-account page and flow creates a fresh account and logs in
        var loginHtml = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(loginHtml).contains("/restore-account").doesNotContain("id=\"backupProgressDialog\"");
        mvc.perform(get("/css/backup-progress.css")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(".backup-progress-dialog")));
        mvc.perform(get("/js/backup-progress.js")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("FocusBackupProgress")));
        var restorePage = mvc.perform(get("/restore-account")).andExpect(status().isOk()).andReturn();
        assertThat(restorePage.getResponse().getContentAsString())
                .containsPattern("<label for=\"restorePassword\">\\s*<span[^>]*>Original account password</span>"
                        + "\\s*<span class=\"field secret\"><input type=\"password\" id=\"restorePassword\""
                        + " name=\"password\" required(?![^>]*disabled)");
        var restoreSession = (MockHttpSession) restorePage.getRequest().getSession();
        var restoreCsrf = (String) restorePage.getRequest().getAttribute("_csrf");
        var restoreForm = org.jsoup.Jsoup.parse(restorePage.getResponse().getContentAsString());
        assertThat(restoreForm.selectFirst("#backupUserLabel").hasAttr("style")).isFalse();
        assertThat(restoreForm.selectFirst("form[action='/restore-account'] button[type=submit]").hasAttr("disabled"))
                .isTrue();
        assertThat(restoreForm.selectFirst("#restoreAccountForm").attr("data-check-url"))
                .isEqualTo("/restore-account/check");
        assertThat(restoreForm.selectFirst("#replaceWorkspaceDialog")).isNotNull();
        assertThat(restoreForm.selectFirst("#replaceWorkspaceDialog svg")).isNotNull();
        assertThat(restoreForm.selectFirst("#replaceWorkspaceDescription").text())
                .contains("already registered", "replace it with the imported contents");
        assertThat(restoreForm.selectFirst("#backupProgressDialog")).isNotNull();
        assertThat(restoreForm.selectFirst("#backupProgressDialog #backupProgressPercent")).isNotNull();
        assertThat(restoreForm.selectFirst("#backupProgressDialog #backupProgressBar")).isNotNull();
        assertThat(restoreForm.selectFirst("#backupProgressDialog #cancelBackupProgress")).isNotNull();
        assertThat(restorePage.getResponse().getContentAsString())
                .contains("backup-progress.css", "backup-progress.js");
        mvc.perform(multipart("/restore-account/users").file(backupPart)
                        .session(restoreSession).header("X-CSRF-TOKEN", restoreCsrf))
                .andExpect(status().isOk()).andExpect(content().json("[]"));

        // Pre-flight check detects already registered email and verifies current account password
        mvc.perform(post("/restore-account/check")
                        .session(restoreSession).header("X-CSRF-TOKEN", restoreCsrf)
                        .param("email", "newdevice@example.org")
                        .param("password", "Private123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registered").value(false));
        mvc.perform(post("/restore-account/check")
                        .session(restoreSession).header("X-CSRF-TOKEN", restoreCsrf)
                        .param("email", "portable@example.org")
                        .param("password", "WrongPass123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registered").value(true))
                .andExpect(jsonPath("$.passwordValid").value(false));
        mvc.perform(post("/restore-account/check")
                        .session(restoreSession).header("X-CSRF-TOKEN", restoreCsrf)
                        .param("email", "portable@example.org")
                        .param("password", "Private123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registered").value(true))
                .andExpect(jsonPath("$.passwordValid").value(true))
                .andExpect(jsonPath("$.email").value("portable@example.org"));

        // Duplicate email without confirmation is still rejected
        mvc.perform(multipart("/restore-account?_csrf=" + restoreCsrf).file(backupPart)
                        .session(restoreSession)
                        .param("email", "portable@example.org")
                        .param("password", "Private123")
                        .param("fullName", "New Device User"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("authError", "This email is already registered. Sign in and restore from Settings."));

        // Confirmed replace with wrong password is rejected and keeps existing account intact
        mvc.perform(multipart("/restore-account?_csrf=" + restoreCsrf).file(backupPart)
                        .session(restoreSession)
                        .param("email", "portable@example.org")
                        .param("password", "WrongPass123")
                        .param("fullName", "Portable User")
                        .param("replaceExisting", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("authError", "The email or password is incorrect for this registered account."));

        // Confirmed replace with valid password overwrites existing workspace contents and signs in
        Workspace.enter(source.accountId());
        try {
            jdbc.update("insert into categories(id,name,color,created_at,updated_at) values (200,'Before Replace Cat','#112233',current_timestamp,current_timestamp)");
            jdbc.update("insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at) values (200,'Before Replace Task',current_date,'YET_TO_START','LOW',200,current_timestamp,current_timestamp)");
        } finally {
            Workspace.leave();
        }
        var replacedLogin = mvc.perform(multipart("/restore-account?_csrf=" + restoreCsrf).file(backupPart)
                        .session(restoreSession)
                        .param("email", "portable@example.org")
                        .param("password", "Private123")
                        .param("fullName", "Portable User")
                        .param("replaceExisting", "true"))
                .andExpect(redirectedUrl("/"))
                .andReturn();
        Cookie replacedJwt = replacedLogin.getResponse().getCookie(JwtService.COOKIE_NAME);
        assertThat(replacedJwt).isNotNull();
        assertThat(jwtService.verify(replacedJwt.getValue()).accountId()).isEqualTo(source.accountId());
        Workspace.enter(source.accountId());
        try {
            Integer beforeTaskCount = jdbc.queryForObject("select count(*) from tasks where name='Before Replace Task'", Integer.class);
            Integer beforeCatCount = jdbc.queryForObject("select count(*) from categories where name='Before Replace Cat'", Integer.class);
            assertThat(beforeTaskCount).isZero();
            assertThat(beforeCatCount).isZero();
        } finally {
            Workspace.leave();
        }

        // Fresh email succeeds and issues JWT cookie (use a new unauthenticated session after replacedLogin invalidated restoreSession)
        var freshRestorePage = mvc.perform(get("/restore-account")).andExpect(status().isOk()).andReturn();
        var freshRestoreSession = (MockHttpSession) freshRestorePage.getRequest().getSession();
        var freshRestoreCsrf = (String) freshRestorePage.getRequest().getAttribute("_csrf");
        var restoredLogin = mvc.perform(multipart("/restore-account?_csrf=" + freshRestoreCsrf).file(backupPart)
                        .session(freshRestoreSession)
                        .param("email", "newdevice@example.org")
                        .param("password", "Private123")
                        .param("fullName", "New Device User"))
                .andExpect(redirectedUrl("/"))
                .andReturn();
        Cookie restoredJwt = restoredLogin.getResponse().getCookie(JwtService.COOKIE_NAME);
        assertThat(restoredJwt).isNotNull();
        var restoredDashboard = mvc.perform(get("/dashboard").cookie(restoredJwt))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(restoredDashboard)
                .contains(", New Device User! 👋")
                .contains("<meta name=\"workspace-theme\" content=\"dark\">")
                .contains("<meta name=\"workspace-sidebar\" content=\"true\">");

        var restoredTrash = mvc.perform(get("/trash").cookie(restoredJwt))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(restoredTrash).contains("Trashed Portable Task");
    }
}
