package com.productivity.app.security;

import com.productivity.framework.security.CsrfProtectionFilter;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies centralized security-filter.xml runtime policy enforcement across module endpoints.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.storage.default-location=",
        "spring.datasource.url=jdbc:h2:mem:sec-enforce-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.seed-demo-data=false",
        "app.storage.root=target/sec-enforce-test-storage",
        "app.security.csrf.enabled=true"
})
class SecurityEnforcementIntegrationTest extends ExistingWorkspaceFixture {

    @Autowired private MockMvc mvc;

    private CsrfSession obtainCsrf() throws Exception {
        MockHttpSession session = new MockHttpSession();
        MvcResult result = mvc.perform(get("/dashboard").session(session))
                .andExpect(status().isOk())
                .andReturn();
        String token = (String) result.getRequest().getAttribute(CsrfProtectionFilter.CSRF_ATTRIBUTE);
        return new CsrfSession(session, token);
    }

    @Test
    @DisplayName("Rejects disallowed HTTP methods on declared routes with 405 Method Not Allowed")
    void enforcesEndpointMethodAllowlist() throws Exception {
        var csrf = obtainCsrf();
        mvc.perform(delete("/tasks/1")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"));
    }

    @Test
    @DisplayName("Default-denies undeclared API and mutating routes with 403 Forbidden")
    void defaultDeniesUndeclaredMutationsAndApiRoutes() throws Exception {
        var csrf = obtainCsrf();
        mvc.perform(post("/api/undeclared/action")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token()))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/undeclared/resource")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Rejects unsupported Content-Type (415) and enforces strict JSON schema validation (400 / 413)")
    void enforcesJsonMediaTypeAndPayloadRules() throws Exception {
        var csrf = obtainCsrf();

        mvc.perform(post("/categories/quick-create")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("name=Ops"))
                .andExpect(status().isUnsupportedMediaType());

        // Unknown field rejected
        mvc.perform(post("/categories/quick-create")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ops\",\"unknownField\":123}"))
                .andExpect(status().isBadRequest());

        // Duplicate JSON keys rejected
        mvc.perform(post("/categories/quick-create")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ops\",\"name\":\"Duplicate\"}"))
                .andExpect(status().isBadRequest());

        // Excessive JSON depth rejected
        mvc.perform(post("/settings/preferences")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"themePreference\":{\"a\":{\"b\":{\"c\":{\"d\":1}}}}}"))
                .andExpect(status().isBadRequest());

        // Invalid enum/regex field rejected
        mvc.perform(post("/settings/preferences")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"themePreference\":\"neon\"}"))
                .andExpect(status().isBadRequest());

        // Oversized payload rejected with 413 Payload Too Large
        String bigName = "A".repeat(4500);
        mvc.perform(post("/categories/quick-create")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(("{\"name\":\"" + bigName + "\"}").getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test
    @DisplayName("Validates path variables, query parameters, and canonical path traversal attempts")
    void enforcesPathAndQueryRegexAndTraversalBlocks() throws Exception {
        mvc.perform(get("/tasks/not-a-number")).andExpect(status().isBadRequest());
        mvc.perform(get("/tasks/0")).andExpect(status().isBadRequest());
        mvc.perform(get("/board").param("date", "not-an-iso-date")).andExpect(status().isBadRequest());
        mvc.perform(get("/tasks/..;jsessionid=1/settings")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Enforces local-only host restrictions (403) and sensitive Cache-Control policies")
    void enforcesLocalOnlyRestrictionsAndCacheControl() throws Exception {
        var csrf = obtainCsrf();

        mvc.perform(post("/settings/storage/reset")
                        .session(csrf.session())
                        .header(CsrfProtectionFilter.CSRF_HEADER, csrf.token())
                        .with(req -> {
                            req.setRemoteAddr("203.0.113.10");
                            return req;
                        }))
                .andExpect(status().isForbidden());

        mvc.perform(get("/settings/data/tasks.csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Cache-Control", containsString("no-cache")));
    }

    private record CsrfSession(MockHttpSession session, String token) {}
}
