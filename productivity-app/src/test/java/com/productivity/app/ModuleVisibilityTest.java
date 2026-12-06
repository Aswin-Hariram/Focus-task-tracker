package com.productivity.app;

import com.productivity.app.security.ExistingWorkspaceFixture;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:module-visibility;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.storage.root=target/test-storage-module-visibility",
        "app.storage.default-location=",
        "app.seed-demo-data=false",
        "focus.modules.board=false",
        "focus.modules.starred=false",
        "focus.modules.overdue=false",
        "focus.modules.history=false",
        "focus.modules.analytics=true"
})
@AutoConfigureMockMvc
class ModuleVisibilityTest extends ExistingWorkspaceFixture {
    @Autowired MockMvc mvc;

    @Test
    void hiddenModulesAreRemovedFromNavigationAndRoutes() throws Exception {
        String dashboard = mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        for (String route : List.of("/board", "/starred", "/overdue", "/history")) {
            assertThat(dashboard).doesNotContain("href=\"" + route + "\"");
            mvc.perform(get(route)).andExpect(status().isNotFound());
        }
        assertThat(dashboard).contains("href=\"/analytics\"");
        mvc.perform(get("/analytics")).andExpect(status().isOk());
    }
}
