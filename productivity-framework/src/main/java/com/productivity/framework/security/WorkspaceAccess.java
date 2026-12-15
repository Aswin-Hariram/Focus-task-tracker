package com.productivity.framework.security;

import com.productivity.core.port.AccountPort;
import com.productivity.core.security.Workspace;
import com.productivity.framework.security.JwtService.JwtClaims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces workspace authentication (JWT cookie/Bearer), binds {@link Workspace} thread context,
 * and allows only explicitly declared public endpoints or public static auth assets.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 3)
public class WorkspaceAccess extends OncePerRequestFilter {
    public static final String WORKSPACE_ID_ATTRIBUTE = "workspaceId";

    private static final Set<String> PUBLIC_ASSETS = Set.of(
            "/favicon.ico",
            "/css/tokens.css",
            "/css/components.css",
            "/css/app.css",
            "/css/auth.css",
            "/css/backup-progress.css",
            "/js/auth.js",
            "/js/backup-progress.js",
            "/js/focus-theme.js",
            "/js/framework-ui.js",
            "/js/maintenance-watch.js",
            "/maintenance",
            "/maintenance.html"
    );
    private static final Pattern AUTH_ART = Pattern.compile("/images/auth/[a-z-]+\\.svg");

    private final JwtService jwtService;
    private final SecurityPolicyRegistry policyRegistry;
    private final AccountPort accounts;

    @Autowired
    public WorkspaceAccess(
            JwtService jwtService,
            SecurityPolicyRegistry policyRegistry,
            @Autowired(required = false) AccountPort accounts) {
        this.jwtService = jwtService;
        this.policyRegistry = policyRegistry;
        this.accounts = accounts;
    }

    public WorkspaceAccess(JwtService jwtService, AccountPort accounts) {
        this(jwtService, SecurityPolicyRegistry.getInstance(), accounts);
    }

    protected WorkspaceAccess() {
        this.jwtService = null;
        this.policyRegistry = SecurityPolicyRegistry.getInstance();
        this.accounts = null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String rawUri = request.getRequestURI();
        if (SecurityUtils.hasUnsafePathSequences(rawUri)) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid request path");
            return;
        }
        String contextPath = request.getContextPath();
        String path = (contextPath != null && !contextPath.isEmpty() && rawUri.startsWith(contextPath))
                ? rawUri.substring(contextPath.length())
                : rawUri;
        if (path.isEmpty()) {
            path = "/";
        }

        String bearerToken = extractBearerToken(request);
        String cookieToken = extractCookieToken(request);
        String rawToken = bearerToken != null ? bearerToken : cookieToken;

        JwtClaims claims = jwtService == null ? null : jwtService.verify(rawToken);
        if (claims != null && accounts != null && !accounts.exists(claims.accountId())) {
            claims = null;
        }
        if (claims == null && cookieToken != null && bearerToken == null && jwtService != null) {
            clearJwtCookie(request, response, jwtService.isCookieSecure());
        }

        boolean isPublic = isPublicPath(request.getMethod(), path);
        if (isPublic) {
            if (claims != null && ("/login".equals(path) || "/register".equals(path) || "/restore-account".equals(path))) {
                response.sendRedirect(request.getContextPath() + ("/restore-account".equals(path) ? "/settings#data-backup" : "/"));
                return;
            }
            chain.doFilter(request, response);
            return;
        }

        if (claims == null || !policyRegistry.isStaticAssetPath(path)) {
            response.setHeader("Cache-Control", "no-store");
        }
        if (claims == null) {
            if (shouldRedirectToLogin(request, bearerToken != null)) {
                response.sendRedirect(request.getContextPath() + "/login");
            } else {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            }
            return;
        }

        UUID id = claims.accountId();
        if (accounts != null) {
            accounts.ensurePrepared(id);
        }
        request.setAttribute("workspaceActive", true);
        request.setAttribute(WORKSPACE_ID_ATTRIBUTE, id);
        Workspace.enter(id);
        try {
            chain.doFilter(request, response);
        } finally {
            Workspace.leave();
            request.removeAttribute(WORKSPACE_ID_ATTRIBUTE);
            request.removeAttribute("workspaceActive");
        }
    }

    private boolean isPublicPath(String method, String path) {
        if (PUBLIC_ASSETS.contains(path) || AUTH_ART.matcher(path).matches()) {
            return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method);
        }
        return policyRegistry.isPublicEndpoint(method, path);
    }

    public static String resolveToken(HttpServletRequest request) {
        String bearer = extractBearerToken(request);
        return bearer != null ? bearer : extractCookieToken(request);
    }

    public static void writeJwtCookie(HttpServletRequest request, HttpServletResponse response, String token,
                                      long maxAgeSeconds, boolean configuredSecure) {
        Cookie cookie = new Cookie(JwtService.COOKIE_NAME, token);
        cookie.setPath(cookiePath(request));
        cookie.setHttpOnly(true);
        cookie.setMaxAge((int) Math.min(Integer.MAX_VALUE, Math.max(0L, maxAgeSeconds)));
        cookie.setSecure(isSecureRequest(request, configuredSecure));
        cookie.setAttribute("SameSite", "Strict");
        response.addCookie(cookie);
    }

    public static void clearJwtCookie(HttpServletRequest request, HttpServletResponse response, boolean configuredSecure) {
        Cookie cookie = new Cookie(JwtService.COOKIE_NAME, "");
        cookie.setPath(cookiePath(request));
        cookie.setHttpOnly(true);
        cookie.setMaxAge(0);
        cookie.setSecure(isSecureRequest(request, configuredSecure));
        cookie.setAttribute("SameSite", "Strict");
        response.addCookie(cookie);
    }

    private static String extractBearerToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.regionMatches(true, 0, JwtService.BEARER_PREFIX, 0, JwtService.BEARER_PREFIX.length())) {
            return null;
        }
        String token = auth.substring(JwtService.BEARER_PREFIX.length()).strip();
        return token.isEmpty() ? null : token;
    }

    private static String extractCookieToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (JwtService.COOKIE_NAME.equals(cookie.getName())) {
                String value = cookie.getValue();
                if (value != null && !value.isBlank()) {
                    return value.strip();
                }
            }
        }
        return null;
    }

    private static boolean shouldRedirectToLogin(HttpServletRequest request, boolean hasBearerHeader) {
        if (!"GET".equals(request.getMethod()) || hasBearerHeader) {
            return false;
        }
        if ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))) {
            return false;
        }
        String accept = request.getHeader("Accept");
        return accept == null || !accept.contains("application/json") || accept.contains("text/html");
    }

    private static String cookiePath(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        return (contextPath == null || contextPath.isEmpty()) ? "/" : contextPath;
    }

    private static boolean isSecureRequest(HttpServletRequest request, boolean configuredSecure) {
        return configuredSecure
                || request.isSecure()
                || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }
}
