package com.productivity.framework.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Verifies at startup that every Spring MVC handler endpoint in {@link RequestMappingHandlerMapping}
 * has an explicit matching policy in {@link SecurityPolicyRegistry}. Fails startup if any route is uncovered.
 */
@Component
public class SecurityPolicyStartupVerifier implements SmartInitializingSingleton {

    private final RequestMappingHandlerMapping handlerMapping;
    private final SecurityPolicyRegistry policyRegistry;

    @Autowired
    public SecurityPolicyStartupVerifier(
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
            SecurityPolicyRegistry policyRegistry) {
        this.handlerMapping = handlerMapping;
        this.policyRegistry = policyRegistry;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> uncovered = findUncoveredRoutes();
        if (!uncovered.isEmpty()) {
            throw new IllegalStateException("Registered controller endpoints missing security-filter.xml policies: "
                    + String.join(", ", uncovered));
        }
    }

    public List<String> findUncoveredRoutes() {
        List<String> uncovered = new ArrayList<>();
        handlerMapping.getHandlerMethods().forEach((info, method) -> {
            Set<String> patterns = info.getPatternValues();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            if (patterns.isEmpty()) {
                return;
            }
            Set<String> httpMethods = methods.isEmpty()
                    ? Set.of("GET", "POST")
                    : methods.stream().map(m -> m.name().toUpperCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
            for (String pattern : patterns) {
                for (String httpMethod : httpMethods) {
                    if (policyRegistry.matchEndpoint(httpMethod, samplePath(pattern)).isEmpty()) {
                        uncovered.add(httpMethod + " " + pattern + " (" + method.getBeanType().getSimpleName() + ")");
                    }
                }
            }
        });
        return uncovered;
    }

    private static String samplePath(String pattern) {
        return pattern
                .replaceAll("\\{[^}]+\\}", "1")
                .replace("/**", "/sample")
                .replace("*", "1");
    }
}
