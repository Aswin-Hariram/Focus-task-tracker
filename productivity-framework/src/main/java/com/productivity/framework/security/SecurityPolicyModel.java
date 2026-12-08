package com.productivity.framework.security;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable security policy model compiled from {@code security-filter.xml} descriptors.
 */
public final class SecurityPolicyModel {
    private SecurityPolicyModel() {}

    public enum AuthMode { REQUIRED, PUBLIC }

    public enum CsrfMode { REQUIRED, EXEMPT }

    public enum RegexMode { FULL, SEARCH }

    public enum FieldType { STRING, BOOLEAN, INTEGER, NUMBER, OBJECT, ARRAY }

    public record RegexRule(
            String qualifiedId,
            String module,
            String id,
            Pattern pattern,
            String rawPattern,
            Integer maxLength,
            RegexMode mode,
            String description
    ) {}

    public record PayloadFieldRule(
            String name,
            FieldType type,
            boolean required,
            boolean nullable,
            Integer minLength,
            Integer maxLength,
            Long min,
            Long max,
            Integer maxItems,
            String regexRef,
            Set<String> enumValues
    ) {}

    public record PayloadRule(
            String qualifiedId,
            long maxBodyBytes,
            int maxJsonDepth,
            boolean allowUnknownFields,
            boolean rejectDuplicateKeys,
            Map<String, PayloadFieldRule> fields
    ) {}

    public record ParamRule(
            String name,
            boolean required,
            String regexRef,
            Integer maxLength,
            boolean allowMultiple
    ) {}

    public record HeaderRule(
            String name,
            boolean required,
            String regexRef,
            int maxLength
    ) {}

    public record PathVarRule(
            String name,
            String regexRef,
            int maxLength
    ) {}

    public record RateLimitRule(
            String id,
            String module,
            String path,
            String method,
            int limit,
            int windowSeconds,
            String description
    ) {}

    public record EndpointPolicy(
            String qualifiedId,
            String module,
            String id,
            String path,
            Set<String> methods,
            AuthMode auth,
            boolean workspaceRequired,
            boolean localOnly,
            CsrfMode csrf,
            Set<String> contentTypes,
            Long maxBodyBytes,
            Integer maxJsonDepth,
            Boolean allowUnknownFields,
            String payloadRuleRef,
            String rateLimitRef,
            String cacheControl,
            Integer concurrencyLimit,
            String description,
            Map<String, PathVarRule> pathVars,
            Map<String, ParamRule> params,
            List<HeaderRule> headers
    ) {}

    public record CsrfConfig(
            boolean enabled,
            String headerName,
            String paramName,
            String cookieName,
            Set<String> safeMethods
    ) {}

    public record RateLimitDefaults(
            boolean enabled,
            int limit,
            int windowSeconds,
            int anonymousLimit,
            int anonymousWindowSeconds,
            int maxBuckets,
            String description
    ) {}

    public record GlobalSecurityConfig(
            boolean securityFilterEnabled,
            Map<String, String> securityHeaders,
            Map<String, String> cacheControlPaths,
            CsrfConfig csrf,
            RateLimitDefaults rateLimitDefaults
    ) {}
}
