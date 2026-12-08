package com.productivity.framework.security;

import com.productivity.framework.security.SecurityPolicyModel.CsrfConfig;
import com.productivity.framework.security.SecurityPolicyModel.CsrfMode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Synchronizer-token and Origin-header CSRF defense driven by {@link SecurityPolicyRegistry}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class CsrfProtectionFilter extends OncePerRequestFilter {

    public static final String CSRF_ATTRIBUTE = "_csrf";
    public static final String CSRF_SESSION_KEY = "FOCUS_CSRF_TOKEN";
    public static final String CSRF_PARAM = "_csrf";
    public static final String CSRF_HEADER = "X-CSRF-TOKEN";
    public static final String XSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String XSRF_HEADER = "X-XSRF-TOKEN";

    private final SecurityPolicyRegistry policyRegistry;
    private final boolean csrfEnabled;
    private final boolean cookieSecure;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired
    public CsrfProtectionFilter(
            SecurityPolicyRegistry policyRegistry,
            @Value("${app.security.csrf.enabled:true}") boolean csrfEnabled,
            @Value("${app.security.jwt.cookie-secure:${SESSION_COOKIE_SECURE:false}}") boolean cookieSecure) {
        this.policyRegistry = policyRegistry;
        this.csrfEnabled = csrfEnabled;
        this.cookieSecure = cookieSecure;
    }

    public CsrfProtectionFilter(boolean csrfEnabled, boolean cookieSecure) {
        this(SecurityPolicyRegistry.getInstance(), csrfEnabled, cookieSecure);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String method = request.getMethod();
        if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
            return false;
        }
        String path = normalizePath(request);
        if (SecurityUtils.hasUnsafePathSequences(path)) {
            return false;
        }
        return policyRegistry.isStaticAssetPath(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        CsrfConfig csrfConfig = policyRegistry.getGlobalConfig().csrf();
        boolean effectiveEnabled = csrfEnabled && csrfConfig.enabled();
        Set<String> safeMethods = csrfConfig.safeMethods();
        String paramName = csrfConfig.paramName();
        String headerName = csrfConfig.headerName();
        String cookieName = csrfConfig.cookieName();

        HttpSession session = request.getSession(true);
        String token = (String) session.getAttribute(CSRF_SESSION_KEY);
        if (token == null) {
            byte[] bytes = new byte[32];
            secureRandom.nextBytes(bytes);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            session.setAttribute(CSRF_SESSION_KEY, token);
        }

        request.setAttribute(CSRF_ATTRIBUTE, token);

        Cookie xsrfCookie = new Cookie(cookieName, token);
        xsrfCookie.setPath("/");
        xsrfCookie.setHttpOnly(false);
        xsrfCookie.setSecure(cookieSecure || request.isSecure()
                || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto")));
        xsrfCookie.setAttribute("SameSite", "Strict");
        response.addCookie(xsrfCookie);

        if (!effectiveEnabled || safeMethods.contains(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = normalizePath(request);
        boolean policyExempt = policyRegistry.matchEndpoint(request.getMethod(), path)
                .map(match -> match.policy().csrf() == CsrfMode.EXEMPT)
                .orElse(false);
        if (policyExempt) {
            filterChain.doFilter(request, response);
            return;
        }

        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank() && !isAllowedOrigin(origin, request)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Cross-origin request rejected");
            return;
        }

        String requestToken = request.getParameter(paramName);
        if (requestToken == null || requestToken.isBlank()) {
            requestToken = request.getHeader(headerName);
        }
        if (requestToken == null || requestToken.isBlank()) {
            requestToken = request.getHeader(XSRF_HEADER);
        }

        if (requestToken == null || !constantTimeEquals(token, requestToken.trim())) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid or missing CSRF token");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String normalizePath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return path.isEmpty() ? "/" : path;
    }

    private boolean isAllowedOrigin(String origin, HttpServletRequest request) {
        try {
            URI originUri = URI.create(origin);
            String originHost = originUri.getHost();
            if (originHost == null) return false;
            String serverName = request.getServerName();
            if (originHost.equalsIgnoreCase(serverName)) return true;
            if ("localhost".equalsIgnoreCase(originHost) || "127.0.0.1".equalsIgnoreCase(originHost)) {
                return "localhost".equalsIgnoreCase(serverName) || "127.0.0.1".equalsIgnoreCase(serverName);
            }
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
