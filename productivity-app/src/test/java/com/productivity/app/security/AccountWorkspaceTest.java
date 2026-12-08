package com.productivity.app.security;

import com.productivity.core.security.Workspace;
import com.productivity.framework.security.JwtService;
import com.productivity.settingsbackup.service.BackupService;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:accounts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
    "app.storage.root=target/test-account-storage"
})
@AutoConfigureMockMvc
class AccountWorkspaceTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwtService;
    @Autowired BackupService backups;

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

        // Local settings exposes single Workspace folder input, copy, edit, restore, and save controls without open button
        String localSettingsHtml = settingsPage.getResponse().getContentAsString();
        assertThat(localSettingsHtml)
                .contains("id=\"workspaceFolderInput\"", "id=\"copyWorkspaceFolder\"",
                        "id=\"editWorkspaceFolder\"", "id=\"restoreWorkspaceFolder\"",
                        "id=\"saveWorkspaceFolder\"")
                .doesNotContain("id=\"openWorkspaceFolder\"")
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
        assertThat(loginHtml).contains("/restore-account");
        var restorePage = mvc.perform(get("/restore-account")).andExpect(status().isOk()).andReturn().getRequest();
        var restoreSession = (MockHttpSession) restorePage.getSession();
        var restoreCsrf = (String) restorePage.getAttribute("_csrf");

        // Duplicate email is rejected
        mvc.perform(multipart("/restore-account?_csrf=" + restoreCsrf).file(backupPart)
                        .session(restoreSession)
                        .param("email", "portable@example.org")
                        .param("password", "Private123")
                        .param("fullName", "New Device User"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("authError", "This email is already registered. Sign in and restore from Settings."));

        // Fresh email succeeds and issues JWT cookie
        var restoredLogin = mvc.perform(multipart("/restore-account?_csrf=" + restoreCsrf).file(backupPart)
                        .session(restoreSession)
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
