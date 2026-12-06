package com.productivity.app.security;

import com.productivity.core.security.Workspace;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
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
}
