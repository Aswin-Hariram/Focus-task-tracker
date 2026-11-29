package com.productivity.category.entity;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public enum CategoryIcon {
    TAG("General"),
    DEVELOPMENT("Development"),
    LEARNING("Learning"),
    TESTING("Testing"),
    DEBUGGING("Debugging"),
    FRONTEND("Frontend"),
    BACKEND("Backend"),
    API("API"),
    DATABASE("Database"),
    TERMINAL("Terminal"),
    GIT_BRANCH("Git branches"),
    PULL_REQUEST("Pull requests"),
    CODE_REVIEW("Code review"),
    DEPLOYMENT("Deployment"),
    PIPELINE("CI/CD pipeline"),
    CLOUD("Cloud"),
    CONTAINERS("Containers"),
    INFRASTRUCTURE("Infrastructure"),
    MONITORING("Monitoring"),
    PERFORMANCE("Performance"),
    SECURITY("Security"),
    AUTHENTICATION("Authentication"),
    NETWORKING("Networking"),
    ARCHITECTURE("Architecture"),
    DOCUMENTATION("Documentation"),
    DESIGN("Design"),
    RESEARCH("Research"),
    PLANNING("Planning"),
    ROADMAP("Roadmap"),
    SPRINT("Sprint"),
    MEETINGS("Meetings"),
    COMMUNICATION("Communication"),
    INCIDENT("Incidents"),
    MAINTENANCE("Maintenance"),
    REFACTORING("Refactoring"),
    AUTOMATION("Automation"),
    ANALYTICS("Analytics"),
    DATA_ENGINEERING("Data engineering"),
    MACHINE_LEARNING("Machine learning"),
    MOBILE("Mobile"),
    WEB("Web"),
    ACCESSIBILITY("Accessibility"),
    QUALITY("Quality assurance"),
    RELEASE("Releases"),
    INTEGRATIONS("Integrations"),
    STORAGE("Storage"),
    ON_CALL("On-call"),
    EXPERIMENTS("Experiments"),
    FOCUS("Focus time"),
    BACKLOG("Backlog");

    private static final Set<String> KEYS = Arrays.stream(values()).map(CategoryIcon::getKey)
            .collect(Collectors.toUnmodifiableSet());
    private final String label;

    CategoryIcon(String label) { this.label = label; }

    public String getKey() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    public String getGroup() {
        return switch (this) {
            case DEVELOPMENT, TESTING, DEBUGGING, FRONTEND, BACKEND, API, DATABASE, TERMINAL, GIT_BRANCH,
                 PULL_REQUEST, CODE_REVIEW, DEPLOYMENT, PIPELINE, CLOUD, CONTAINERS, INFRASTRUCTURE,
                 MONITORING, PERFORMANCE, SECURITY, AUTHENTICATION, NETWORKING, REFACTORING, AUTOMATION,
                 DATA_ENGINEERING, MACHINE_LEARNING, MOBILE, WEB, ACCESSIBILITY, QUALITY, RELEASE, INTEGRATIONS -> "Development";
            case LEARNING, DOCUMENTATION, RESEARCH, EXPERIMENTS -> "Learning";
            case PLANNING, ROADMAP, SPRINT, MEETINGS, COMMUNICATION, INCIDENT, MAINTENANCE, ON_CALL, BACKLOG -> "Work";
            case FOCUS -> "Personal";
            default -> "Other";
        };
    }

    public String getLabel() { return label; }

    public static boolean isKnown(String key) { return key != null && KEYS.contains(key); }

    public static String keyOrDefault(String key) { return isKnown(key) ? key : TAG.getKey(); }
}
