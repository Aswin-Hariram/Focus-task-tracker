package com.productivity.app.security;

import com.productivity.framework.security.WorkspaceAccess;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.test.context.bean.override.convention.TestBean;

/** Runs existing single-workspace controller fixtures against their directly seeded database. */
public abstract class ExistingWorkspaceFixture {
    @TestBean
    WorkspaceAccess workspaceAccess;

    static WorkspaceAccess workspaceAccess() {
        return new WorkspaceAccess() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                request.setAttribute("workspaceActive", true);
                chain.doFilter(request, response);
            }
        };
    }
}
