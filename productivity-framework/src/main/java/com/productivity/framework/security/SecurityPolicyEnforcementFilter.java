package com.productivity.framework.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.framework.security.JsonPayloadValidator.ValidationFailure;
import com.productivity.framework.security.SecurityPolicyModel.*;
import com.productivity.framework.security.SecurityPolicyRegistry.EndpointMatch;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Central policy-enforcement filter backed by per-module {@code security-filter.xml} descriptors.
 * Enforces canonical path hygiene, method allowlists, local-only restrictions, Content-Type checks,
 * body size limits, JSON payload schema validation, path/query/header regex rules, and concurrency limits.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
public class SecurityPolicyEnforcementFilter extends OncePerRequestFilter {

    private final SecurityPolicyRegistry policyRegistry;
    private final JsonPayloadValidator payloadValidator;
    private final Map<String, Semaphore> concurrencySemaphores = new ConcurrentHashMap<>();

    @Autowired
    public SecurityPolicyEnforcementFilter(SecurityPolicyRegistry policyRegistry, ObjectMapper objectMapper) {
        this.policyRegistry = policyRegistry;
        this.payloadValidator = new JsonPayloadValidator(objectMapper);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String rawUri = request.getRequestURI();
        if (SecurityUtils.hasUnsafePathSequences(rawUri)) {
            reject(request, response, HttpServletResponse.SC_BAD_REQUEST, "Invalid request path");
            return;
        }

        String path = normalizePath(request);
        String method = request.getMethod() == null ? "GET" : request.getMethod().toUpperCase(Locale.ROOT);

        if (("GET".equals(method) || "HEAD".equals(method)) && policyRegistry.isStaticAssetPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<EndpointMatch> matched = policyRegistry.matchEndpoint(method, path);
        if (matched.isEmpty()) {
            List<EndpointPolicy> pathPolicies = policyRegistry.matchingPathPolicies(path);
            if (!pathPolicies.isEmpty()) {
                Set<String> allowed = new LinkedHashSet<>();
                for (EndpointPolicy ep : pathPolicies) {
                    allowed.addAll(ep.methods());
                }
                response.setHeader("Allow", String.join(", ", allowed));
                reject(request, response, HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Method not allowed");
                return;
            }
            if (isStrictUnmatchedRequest(request, method, path)) {
                reject(request, response, HttpServletResponse.SC_FORBIDDEN, "Endpoint is not authorized by security policy");
                return;
            }
            // Authenticated unmatched GET requests fall through to Spring's 404 handler
            filterChain.doFilter(request, response);
            return;
        }

        EndpointPolicy ep = matched.get().policy();
        Map<String, String> pathVars = matched.get().pathVariables();

        if (ep.localOnly() && !SecurityUtils.isLoopbackAddress(request.getRemoteAddr())) {
            reject(request, response, HttpServletResponse.SC_FORBIDDEN, "This action is restricted to local host access");
            return;
        }

        if (ep.workspaceRequired() && !Boolean.TRUE.equals(request.getAttribute("workspaceActive"))) {
            reject(request, response, HttpServletResponse.SC_UNAUTHORIZED, "Active workspace required");
            return;
        }

        if (!validatePathVars(ep, pathVars)) {
            reject(request, response, HttpServletResponse.SC_BAD_REQUEST, "Invalid path parameter");
            return;
        }

        if (!validateHeaders(ep, request)) {
            reject(request, response, HttpServletResponse.SC_BAD_REQUEST, "Invalid request header");
            return;
        }

        String contentType = baseMediaType(request.getContentType());
        boolean isMultipart = "multipart/form-data".equals(contentType);

        if (!isMultipart && !validateQueryAndFormParams(ep, request)) {
            reject(request, response, HttpServletResponse.SC_BAD_REQUEST, "Invalid request parameter");
            return;
        }

        if (ep.cacheControl() != null && !ep.cacheControl().isBlank()) {
            response.setHeader("Cache-Control", ep.cacheControl());
            response.setHeader("Pragma", "no-cache");
            response.setDateHeader("Expires", 0);
        }

        HttpServletRequest effectiveRequest = request;
        if (hasBodyPotential(method)) {
            if (!validateContentType(ep, contentType, request.getContentLengthLong())) {
                reject(request, response, HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "Unsupported content type");
                return;
            }

            if (isMultipart) {
                long declaredLen = request.getContentLengthLong();
                if (ep.maxBodyBytes() != null && ep.maxBodyBytes() > 0 && declaredLen > ep.maxBodyBytes()) {
                    reject(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Upload exceeds maximum size");
                    return;
                }
            } else if ("application/json".equals(contentType) || ep.payloadRuleRef() != null) {
                PayloadRule payloadRule = ep.payloadRuleRef() != null
                        ? policyRegistry.findPayloadRule(ep.module(), ep.payloadRuleRef()).orElse(null)
                        : null;
                long effectiveMaxBytes = resolveMaxBodyBytes(ep, payloadRule);
                if (request.getContentLengthLong() > effectiveMaxBytes) {
                    reject(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Payload exceeds allowed size limit");
                    return;
                }
                RepeatableRequestWrapper wrapped;
                try {
                    wrapped = RepeatableRequestWrapper.readBounded(request, effectiveMaxBytes);
                } catch (RepeatableRequestWrapper.PayloadTooLargeException ex) {
                    reject(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, ex.getMessage());
                    return;
                }
                try {
                    payloadValidator.validate(wrapped.getCachedBody(), payloadRule, ep.module(),
                            policyRegistry, ep.maxJsonDepth(), ep.allowUnknownFields());
                } catch (ValidationFailure vf) {
                    reject(request, response, HttpServletResponse.SC_BAD_REQUEST, vf.getMessage());
                    return;
                }
                effectiveRequest = wrapped;
            } else if (ep.maxBodyBytes() != null && ep.maxBodyBytes() > 0 && request.getContentLengthLong() > ep.maxBodyBytes()) {
                reject(request, response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "Payload exceeds allowed size limit");
                return;
            }
        }

        Semaphore semaphore = null;
        if (ep.concurrencyLimit() != null && ep.concurrencyLimit() > 0) {
            semaphore = concurrencySemaphores.computeIfAbsent(ep.qualifiedId(), k -> new Semaphore(ep.concurrencyLimit()));
            if (!semaphore.tryAcquire()) {
                response.setHeader("Retry-After", "5");
                reject(request, response, 429, "Too many concurrent requests for this operation");
                return;
            }
        }

        try {
            filterChain.doFilter(effectiveRequest, response);
        } finally {
            if (semaphore != null) {
                semaphore.release();
            }
        }
    }

    private boolean validatePathVars(EndpointPolicy ep, Map<String, String> pathVars) {
        if (ep.pathVars().isEmpty()) {
            return true;
        }
        for (Map.Entry<String, PathVarRule> entry : ep.pathVars().entrySet()) {
            PathVarRule rule = entry.getValue();
            String value = pathVars.get(rule.name());
            if (value == null || value.length() > rule.maxLength()) {
                return false;
            }
            if (rule.regexRef() != null && !policyRegistry.matchesRegex(ep.module(), rule.regexRef(), value)) {
                return false;
            }
        }
        return true;
    }

    private boolean validateHeaders(EndpointPolicy ep, HttpServletRequest request) {
        if (ep.headers().isEmpty()) {
            return true;
        }
        for (HeaderRule rule : ep.headers()) {
            String value = request.getHeader(rule.name());
            if (value == null || value.isBlank()) {
                if (rule.required()) {
                    return false;
                }
                continue;
            }
            if (value.length() > rule.maxLength()) {
                return false;
            }
            if (rule.regexRef() != null && !policyRegistry.matchesRegex(ep.module(), rule.regexRef(), value)) {
                return false;
            }
        }
        return true;
    }

    private boolean validateQueryAndFormParams(EndpointPolicy ep, HttpServletRequest request) {
        if (ep.params().isEmpty()) {
            return true;
        }
        for (ParamRule rule : ep.params().values()) {
            String[] values = request.getParameterValues(rule.name());
            if (values == null || values.length == 0) {
                if (rule.required()) {
                    return false;
                }
                continue;
            }
            if (!rule.allowMultiple() && values.length > 1) {
                return false;
            }
            for (String value : values) {
                if (value == null) {
                    continue;
                }
                if (rule.maxLength() != null && value.length() > rule.maxLength()) {
                    return false;
                }
                if (value.isEmpty() && !rule.required()) {
                    continue;
                }
                if (rule.regexRef() != null && !policyRegistry.matchesRegex(ep.module(), rule.regexRef(), value)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean validateContentType(EndpointPolicy ep, String contentType, long contentLength) {
        if (ep.contentTypes().isEmpty()) {
            return true;
        }
        if (contentType == null || contentType.isBlank()) {
            // Allow body-less action POSTs unless the policy specifically requires a JSON payload schema or body content type
            return ep.payloadRuleRef() == null && contentLength <= 0 && !ep.contentTypes().contains("application/json");
        }
        return ep.contentTypes().contains(contentType) || ep.contentTypes().contains("*/*");
    }

    private long resolveMaxBodyBytes(EndpointPolicy ep, PayloadRule payloadRule) {
        if (ep.maxBodyBytes() != null) {
            return ep.maxBodyBytes();
        }
        return payloadRule != null ? payloadRule.maxBodyBytes() : 65_536L;
    }

    private static boolean hasBodyPotential(String method) {
        return "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method) || "DELETE".equals(method);
    }

    private static boolean isStrictUnmatchedRequest(HttpServletRequest request, String method, String path) {
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            return true;
        }
        if (path.startsWith("/api/")) {
            return true;
        }
        if ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))) {
            return true;
        }
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains("application/json") && !accept.contains("text/html");
    }

    private static String baseMediaType(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            return null;
        }
        int semicolon = rawContentType.indexOf(';');
        String base = semicolon >= 0 ? rawContentType.substring(0, semicolon) : rawContentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizePath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return path.isEmpty() ? "/" : path;
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, int status, String message) throws IOException {
        if (isJsonRequest(request)) {
            response.setStatus(status);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"success\":false,\"status\":" + status + ",\"error\":\"" + escapeJson(message) + "\"}");
        } else {
            response.sendError(status, message);
        }
    }

    private static boolean isJsonRequest(HttpServletRequest request) {
        if ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))) {
            return true;
        }
        String accept = request.getHeader("Accept");
        String contentType = request.getContentType();
        return (accept != null && accept.contains("application/json") && !accept.contains("text/html"))
                || (contentType != null && contentType.contains("application/json"));
    }

    private static String escapeJson(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}
