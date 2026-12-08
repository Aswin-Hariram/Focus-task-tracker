package com.productivity.framework.security;

import com.productivity.framework.security.SecurityPolicyModel.GlobalSecurityConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Applies centralized HTTP security headers and default cache-control policies from {@link SecurityPolicyRegistry}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    private final SecurityPolicyRegistry policyRegistry;

    @Autowired
    public SecurityHeadersFilter(SecurityPolicyRegistry policyRegistry) {
        this.policyRegistry = policyRegistry;
    }

    public SecurityHeadersFilter() {
        this(SecurityPolicyRegistry.getInstance());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        GlobalSecurityConfig config = policyRegistry.getGlobalConfig();
        if (config.securityFilterEnabled()) {
            for (Map.Entry<String, String> entry : config.securityHeaders().entrySet()) {
                if ("Strict-Transport-Security".equalsIgnoreCase(entry.getKey())) {
                    if (request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) {
                        response.setHeader(entry.getKey(), entry.getValue());
                    }
                } else {
                    response.setHeader(entry.getKey(), entry.getValue());
                }
            }

            String uri = request.getRequestURI();
            for (Map.Entry<String, String> pathRule : config.cacheControlPaths().entrySet()) {
                if (uri.contains(pathRule.getKey()) || uri.startsWith(pathRule.getKey())) {
                    response.setHeader("Cache-Control", pathRule.getValue());
                    response.setHeader("Pragma", "no-cache");
                    response.setDateHeader("Expires", 0);
                    break;
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
