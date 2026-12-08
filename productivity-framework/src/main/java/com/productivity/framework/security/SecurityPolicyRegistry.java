package com.productivity.framework.security;

import com.productivity.framework.security.SecurityPolicyModel.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;

/**
 * Immutable compiled registry of all module security policies, regex rules, payload rules,
 * rate-limit rules, and global HTTP hardening configuration.
 */
@Component
public class SecurityPolicyRegistry {
    private static volatile SecurityPolicyRegistry INSTANCE;

    private final Set<String> loadedModules;
    private final Map<String, RegexRule> regexRules;
    private final Map<String, PayloadRule> payloadRules;
    private final Map<String, RateLimitRule> rateLimitRulesById;
    private final List<RateLimitRule> rateLimitRules;
    private final List<EndpointPolicy> endpoints;
    private final GlobalSecurityConfig globalConfig;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public SecurityPolicyRegistry() {
        this(SecurityPolicyLoader.loadFromClasspath());
    }

    private SecurityPolicyRegistry(SecurityPolicyRegistry source) {
        this(source.loadedModules, source.regexRules, source.payloadRules,
                source.rateLimitRulesById, source.rateLimitRules, source.endpoints, source.globalConfig);
        INSTANCE = this;
    }

    public SecurityPolicyRegistry(
            Set<String> loadedModules,
            Map<String, RegexRule> regexRules,
            Map<String, PayloadRule> payloadRules,
            Map<String, RateLimitRule> rateLimitRulesById,
            List<RateLimitRule> rateLimitRules,
            List<EndpointPolicy> endpoints,
            GlobalSecurityConfig globalConfig) {
        this.loadedModules = Collections.unmodifiableSet(new LinkedHashSet<>(loadedModules));
        this.regexRules = Collections.unmodifiableMap(new LinkedHashMap<>(regexRules));
        this.payloadRules = Collections.unmodifiableMap(new LinkedHashMap<>(payloadRules));
        this.rateLimitRulesById = Collections.unmodifiableMap(new LinkedHashMap<>(rateLimitRulesById));
        this.rateLimitRules = List.copyOf(rateLimitRules);
        this.endpoints = List.copyOf(sortBySpecificity(endpoints));
        this.globalConfig = globalConfig;
    }

    public static SecurityPolicyRegistry getInstance() {
        SecurityPolicyRegistry current = INSTANCE;
        if (current == null) {
            synchronized (SecurityPolicyRegistry.class) {
                current = INSTANCE;
                if (current == null) {
                    current = SecurityPolicyLoader.loadFromClasspath();
                    INSTANCE = current;
                }
            }
        }
        return current;
    }

    public Set<String> getLoadedModules() { return loadedModules; }
    public GlobalSecurityConfig getGlobalConfig() { return globalConfig; }
    public List<EndpointPolicy> getEndpoints() { return endpoints; }
    public Map<String, RegexRule> getRegexRules() { return regexRules; }
    public Map<String, PayloadRule> getPayloadRules() { return payloadRules; }
    public List<RateLimitRule> getRateLimitRules() { return rateLimitRules; }

    public Optional<RegexRule> findRegexRule(String module, String ref) {
        String key = SecurityPolicyLoader.resolveQualifiedKey(regexRules, module, ref);
        return key == null ? Optional.empty() : Optional.ofNullable(regexRules.get(key));
    }

    public RegexRule requireRegexRule(String ref) {
        return findRegexRule("common", ref)
                .orElseThrow(() -> new IllegalArgumentException("Unknown security regex rule: " + ref));
    }

    public boolean matchesRegex(String ref, CharSequence input) {
        if (input == null) return false;
        RegexRule rule = requireRegexRule(ref);
        if (rule.maxLength() != null && input.length() > rule.maxLength()) {
            return false;
        }
        return rule.mode() == RegexMode.SEARCH
                ? rule.pattern().matcher(input).find()
                : rule.pattern().matcher(input).matches();
    }

    public boolean matchesRegex(String module, String ref, CharSequence input) {
        if (input == null) return false;
        RegexRule rule = findRegexRule(module, ref)
                .orElseThrow(() -> new IllegalArgumentException("Unknown security regex rule '" + ref + "' for module " + module));
        if (rule.maxLength() != null && input.length() > rule.maxLength()) {
            return false;
        }
        return rule.mode() == RegexMode.SEARCH
                ? rule.pattern().matcher(input).find()
                : rule.pattern().matcher(input).matches();
    }

    public Optional<PayloadRule> findPayloadRule(String module, String ref) {
        String key = SecurityPolicyLoader.resolveQualifiedKey(payloadRules, module, ref);
        return key == null ? Optional.empty() : Optional.ofNullable(payloadRules.get(key));
    }

    public Optional<EndpointMatch> matchEndpoint(String method, String canonicalPath) {
        if (canonicalPath == null) return Optional.empty();
        String upperMethod = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        for (EndpointPolicy ep : endpoints) {
            if (ep.methods().contains(upperMethod) && matchesPath(ep.path(), canonicalPath)) {
                Map<String, String> vars = extractVars(ep.path(), canonicalPath);
                return Optional.of(new EndpointMatch(ep, vars));
            }
        }
        return Optional.empty();
    }

    public List<EndpointPolicy> matchingPathPolicies(String canonicalPath) {
        if (canonicalPath == null) return List.of();
        List<EndpointPolicy> matches = new ArrayList<>();
        for (EndpointPolicy ep : endpoints) {
            if (matchesPath(ep.path(), canonicalPath)) {
                matches.add(ep);
            }
        }
        return matches;
    }

    public boolean isPublicEndpoint(String method, String canonicalPath) {
        return matchEndpoint(method, canonicalPath)
                .map(match -> match.policy().auth() == AuthMode.PUBLIC)
                .orElse(false);
    }

    public boolean isStaticAssetPath(String canonicalPath) {
        if (canonicalPath == null) return false;
        return canonicalPath.startsWith("/css/")
                || canonicalPath.startsWith("/js/")
                || canonicalPath.startsWith("/images/")
                || canonicalPath.startsWith("/webjars/")
                || "/favicon.ico".equals(canonicalPath)
                || "/maintenance".equals(canonicalPath)
                || "/maintenance.html".equals(canonicalPath);
    }

    public RateLimitRule findMatchingRateLimitRule(String canonicalPath, String method) {
        String path = canonicalPath == null ? "/" : canonicalPath;
        String reqMethod = method != null ? method.toUpperCase(Locale.ROOT) : "GET";
        Optional<EndpointMatch> endpointMatch = matchEndpoint(reqMethod, path);
        if (endpointMatch.isPresent() && endpointMatch.get().policy().rateLimitRef() != null) {
            EndpointPolicy ep = endpointMatch.get().policy();
            String key = SecurityPolicyLoader.resolveQualifiedKey(rateLimitRulesById, ep.module(), ep.rateLimitRef());
            if (key != null) {
                return rateLimitRulesById.get(key);
            }
        }
        for (RateLimitRule rule : rateLimitRules) {
            boolean methodMatches = "*".equals(rule.method()) || rule.method().equalsIgnoreCase(reqMethod);
            boolean pathMatches = matchesRateLimitPath(rule.path(), path);
            if (methodMatches && pathMatches) {
                return rule;
            }
        }
        RateLimitDefaults defaults = globalConfig.rateLimitDefaults();
        return new RateLimitRule(null, "framework", "*", "*", defaults.limit(), defaults.windowSeconds(), defaults.description());
    }

    private boolean matchesRateLimitPath(String pattern, String path) {
        if (pattern.contains("*") || pattern.contains("{")) {
            return pathMatcher.match(pattern, path);
        }
        return path.equals(pattern) || path.startsWith(pattern.endsWith("/") ? pattern : pattern + "/") || path.startsWith(pattern);
    }

    private boolean matchesPath(String pattern, String path) {
        if (pattern.equals(path)) return true;
        return pathMatcher.match(pattern, path);
    }

    private Map<String, String> extractVars(String pattern, String path) {
        if (!pattern.contains("{")) return Map.of();
        try {
            return pathMatcher.extractUriTemplateVariables(pattern, path);
        } catch (IllegalStateException ex) {
            return Map.of();
        }
    }

    private List<EndpointPolicy> sortBySpecificity(List<EndpointPolicy> input) {
        List<EndpointPolicy> sorted = new ArrayList<>(input);
        Comparator<String> pathComparator = pathMatcher.getPatternComparator("/");
        sorted.sort((a, b) -> {
            int cmp = pathComparator.compare(a.path(), b.path());
            if (cmp != 0) return cmp;
            return a.qualifiedId().compareTo(b.qualifiedId());
        });
        return sorted;
    }

    public record EndpointMatch(EndpointPolicy policy, Map<String, String> pathVariables) {}
}
