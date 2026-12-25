package com.productivity.app.architecture;

import com.productivity.framework.security.SecurityPolicyModel.EndpointPolicy;
import com.productivity.framework.security.SecurityPolicyRegistry;
import com.productivity.framework.security.SecurityPolicyStartupVerifier;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.asm.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Automated architectural governance suite verifying module boundaries, acyclic POM/bytecode graphs,
 * single-owner static/template resources, and 100% security-filter.xml coverage.
 */
@SpringBootTest
@TestPropertySource(properties = {
        "app.storage.default-location=",
        "spring.datasource.url=jdbc:h2:mem:arch-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.seed-demo-data=false",
        "app.storage.root=target/arch-test-storage"
})
class ArchitectureBoundariesTest {

    private static final List<String> ALL_MODULES = List.of(
            "productivity-core",
            "productivity-framework",
            "productivity-category",
            "productivity-task",
            "productivity-attachment",
            "productivity-progress",
            "productivity-board",
            "productivity-starred",
            "productivity-remember",
            "productivity-overdue",
            "productivity-leave-work",
            "productivity-history",
            "productivity-analytics",
            "productivity-settings-backup",
            "productivity-app"
    );

    private static final List<String> FEATURE_MODULES = List.of(
            "productivity-category",
            "productivity-task",
            "productivity-attachment",
            "productivity-progress",
            "productivity-board",
            "productivity-starred",
            "productivity-remember",
            "productivity-overdue",
            "productivity-leave-work",
            "productivity-history",
            "productivity-analytics",
            "productivity-settings-backup"
    );

    private static final Map<String, String> API_MODULE_OWNERS = Map.ofEntries(
            Map.entry("framework", "productivity-framework"),
            Map.entry("app", "productivity-app"),
            Map.entry("category", "productivity-category"),
            Map.entry("task", "productivity-task"),
            Map.entry("attachment", "productivity-attachment"),
            Map.entry("progress", "productivity-progress"),
            Map.entry("board", "productivity-board"),
            Map.entry("starred", "productivity-starred"),
            Map.entry("remember", "productivity-remember"),
            Map.entry("overdue", "productivity-overdue"),
            Map.entry("leave-work", "productivity-leave-work"),
            Map.entry("history", "productivity-history"),
            Map.entry("analytics", "productivity-analytics"),
            Map.entry("settings-backup", "productivity-settings-backup")
    );

    private static final Map<String, String> CONTROLLER_PACKAGE_TO_SECURITY_MODULE = Map.ofEntries(
            Map.entry("com.productivity.app.web", "app"),
            Map.entry("org.springframework.boot.autoconfigure.web.servlet.error", "app"),
            Map.entry("com.productivity.category.controller", "category"),
            Map.entry("com.productivity.task.controller", "task"),
            Map.entry("com.productivity.attachment.controller", "attachment"),
            Map.entry("com.productivity.progress.controller", "progress"),
            Map.entry("com.productivity.board.controller", "board"),
            Map.entry("com.productivity.starred.controller", "starred"),
            Map.entry("com.productivity.remember.controller", "remember"),
            Map.entry("com.productivity.overdue.controller", "overdue"),
            Map.entry("com.productivity.leavework", "leave-work"),
            Map.entry("com.productivity.history.controller", "history"),
            Map.entry("com.productivity.analytics.controller", "analytics"),
            Map.entry("com.productivity.settingsbackup.controller", "settings-backup")
    );

    @Autowired private SecurityPolicyRegistry securityRegistry;
    @Autowired private SecurityPolicyStartupVerifier startupVerifier;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping handlerMapping;

    @Test
    @DisplayName("Maven module dependency graph is strictly acyclic and enforces layer rules")
    void mavenDependencyGraphIsAcyclicAndRespectsLayers() throws Exception {
        Path root = resolveRepoRoot();
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (String module : ALL_MODULES) {
            deps.put(module, readInternalDependencies(root.resolve(module).resolve("pom.xml")));
        }

        assertThat(deps.get("productivity-core")).isEmpty();
        assertThat(deps.get("productivity-framework")).containsExactly("productivity-core");
        for (String feature : FEATURE_MODULES) {
            assertThat(deps.get(feature))
                    .as("Feature module %s must not depend on productivity-app", feature)
                    .doesNotContain("productivity-app")
                    .contains("productivity-core", "productivity-framework");
        }

        // Topological sort detects any cycle across internal modules
        Set<String> visiting = new HashSet<>();
        Set<String> visited = new HashSet<>();
        for (String module : ALL_MODULES) {
            assertNoCycle(module, deps, visiting, visited);
        }
    }

    @Test
    @DisplayName("Bytecode references obey clean modular boundaries and keep servlet filters inside framework")
    void bytecodeBoundariesAndFilterCentralizationEnforced() throws Exception {
        Path root = resolveRepoRoot();

        for (String module : ALL_MODULES) {
            Path classesDir = root.resolve(module).resolve("target/classes");
            assertThat(Files.isDirectory(classesDir)).as("Compiled classes missing for %s", module).isTrue();

            List<ClassRefSummary> refs = scanCompiledClasses(classesDir);
            for (ClassRefSummary cls : refs) {
                if ("productivity-core".equals(module)) {
                    assertThat(cls.referencedInternalNames())
                            .as("productivity-core class %s must remain framework/web-independent", cls.className())
                            .noneMatch(name -> name.startsWith("jakarta/servlet/")
                                    || name.startsWith("org/springframework/web/")
                                    || name.startsWith("com/productivity/framework/")
                                    || name.startsWith("com/productivity/app/")
                                    || isFeaturePackageInternalName(name));
                } else if ("productivity-framework".equals(module)) {
                    assertThat(cls.referencedInternalNames())
                            .as("productivity-framework class %s must not depend on app or feature modules", cls.className())
                            .noneMatch(name -> name.startsWith("com/productivity/app/") || isFeaturePackageInternalName(name));
                } else if (FEATURE_MODULES.contains(module)) {
                    assertThat(cls.referencedInternalNames())
                            .as("Feature class %s in %s must not reference productivity-app", cls.className(), module)
                            .noneMatch(name -> name.startsWith("com/productivity/app/"));
                    assertThat(cls.implementsServletFilter())
                            .as("Feature module %s must not define custom Servlet Filters (%s); use productivity-framework", module, cls.className())
                            .isFalse();
                } else if ("productivity-app".equals(module)) {
                    assertThat(cls.implementsServletFilter())
                            .as("productivity-app must not define Servlet Filters (%s); use productivity-framework", cls.className())
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("Every API module owns its security-filter.xml and covers 100% of controller endpoints")
    void everyControllerRouteMapsToOwningModuleSecurityPolicy() {
        Path root = resolveRepoRoot();
        for (Map.Entry<String, String> entry : API_MODULE_OWNERS.entrySet()) {
            Path descriptor = root.resolve(entry.getValue())
                    .resolve("src/main/resources/security")
                    .resolve(entry.getKey())
                    .resolve("security-filter.xml");
            assertThat(Files.isRegularFile(descriptor))
                    .as("Missing module security descriptor: %s", descriptor)
                    .isTrue();
            assertThat(securityRegistry.getLoadedModules())
                    .as("Module policy '%s' must be active in SecurityPolicyRegistry", entry.getKey())
                    .contains(entry.getKey());
        }

        assertThat(startupVerifier.findUncoveredRoutes()).isEmpty();

        handlerMapping.getHandlerMethods().forEach((info, handlerMethod) -> {
            String pkg = handlerMethod.getBeanType().getPackageName();
            String expectedModule = CONTROLLER_PACKAGE_TO_SECURITY_MODULE.get(pkg);
            assertThat(expectedModule)
                    .as("Controller %s belongs to an unmapped package %s", handlerMethod.getBeanType().getName(), pkg)
                    .isNotNull();

            Set<String> patterns = info.getPatternValues();
            Set<org.springframework.web.bind.annotation.RequestMethod> methods = info.getMethodsCondition().getMethods();
            Set<String> httpMethods = methods.isEmpty()
                    ? Set.of("GET", "POST")
                    : methods.stream().map(m -> m.name().toUpperCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());

            for (String pattern : patterns) {
                for (String httpMethod : httpMethods) {
                    String probe = pattern.replaceAll("\\{[^}]+\\}", "1").replace("/**", "/sample").replace("*", "1");
                    EndpointPolicy matched = securityRegistry.matchEndpoint(httpMethod, probe)
                            .map(SecurityPolicyRegistry.EndpointMatch::policy)
                            .orElse(null);
                    assertThat(matched)
                            .as("Missing endpoint policy for %s %s", httpMethod, pattern)
                            .isNotNull();
                    assertThat(matched.module())
                            .as("Endpoint %s %s handled by %s must be declared in module '%s'",
                                    httpMethod, pattern, handlerMethod.getBeanType().getSimpleName(), expectedModule)
                            .isEqualTo(expectedModule);
                }
            }
        });
    }

    @Test
    @DisplayName("Static UI assets and Thymeleaf templates have a single canonical module owner")
    void staticAssetsAndTemplatesHaveNoCrossModuleDuplicates() throws IOException {
        Path root = resolveRepoRoot();
        Map<String, String> seenResources = new LinkedHashMap<>();

        for (String module : ALL_MODULES) {
            Path resDir = root.resolve(module).resolve("src/main/resources");
            for (String sub : List.of("static", "templates")) {
                Path base = resDir.resolve(sub);
                if (!Files.isDirectory(base)) continue;
                try (Stream<Path> walk = Files.walk(base)) {
                    for (Path file : walk.filter(Files::isRegularFile).toList()) {
                        String filename = file.getFileName().toString();
                        if (".gitkeep".equals(filename)) continue;
                        String relKey = sub + "/" + base.relativize(file).toString().replace('\\', '/');
                        String previousOwner = seenResources.putIfAbsent(relKey, module);
                        assertThat(previousOwner)
                                .as("Duplicate resource path '%s' owned by both %s and %s", relKey, previousOwner, module)
                                .isNull();
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("productivity-app contains only shell/bootstrap/account/dashboard infrastructure")
    void appModuleContainsOnlyApprovedShellClasses() throws IOException {
        Path appJava = resolveRepoRoot().resolve("productivity-app/src/main/java");
        Set<String> allowedSimpleNames = Set.of(
                "ProductivityApplication.java",
                "EmbeddedPostgresSupport.java",
                "WorkspaceDatabase.java",
                "DemoDataConfiguration.java",
                "Accounts.java",
                "AuthController.java",
                "DashboardController.java",
                "GlobalWebAdvice.java",
                "MaintenanceController.java"
        );
        try (Stream<Path> walk = Files.walk(appJava)) {
            List<String> files = walk.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".java"))
                    .toList();
            assertThat(files).containsExactlyInAnyOrderElementsOf(allowedSimpleNames);
        }
    }

    private static boolean isFeaturePackageInternalName(String internalName) {
        return internalName.startsWith("com/productivity/category/")
                || internalName.startsWith("com/productivity/task/")
                || internalName.startsWith("com/productivity/attachment/")
                || internalName.startsWith("com/productivity/progress/")
                || internalName.startsWith("com/productivity/board/")
                || internalName.startsWith("com/productivity/starred/")
                || internalName.startsWith("com/productivity/overdue/")
                || internalName.startsWith("com/productivity/leavework/")
                || internalName.startsWith("com/productivity/history/")
                || internalName.startsWith("com/productivity/analytics/")
                || internalName.startsWith("com/productivity/settingsbackup/");
    }

    private static Path resolveRepoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(cwd.resolve("productivity-core"))) {
            return cwd;
        }
        if (cwd.getParent() != null && Files.isDirectory(cwd.getParent().resolve("productivity-core"))) {
            return cwd.getParent();
        }
        throw new IllegalStateException("Cannot locate multi-module repository root from " + cwd);
    }

    private static Set<String> readInternalDependencies(Path pomFile) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var doc = dbf.newDocumentBuilder().parse(pomFile.toFile());
        NodeList nodes = doc.getElementsByTagName("dependency");
        Set<String> internal = new LinkedHashSet<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element dep = (Element) nodes.item(i);
            String groupId = childText(dep, "groupId");
            String artifactId = childText(dep, "artifactId");
            if ("com.productivity".equals(groupId) && artifactId != null) {
                internal.add(artifactId);
            }
        }
        return internal;
    }

    private static String childText(Element parent, String tag) {
        NodeList children = parent.getElementsByTagName(tag);
        if (children.getLength() == 0) return null;
        return children.item(0).getTextContent().strip();
    }

    private static void assertNoCycle(String node, Map<String, Set<String>> graph,
                                      Set<String> visiting, Set<String> visited) {
        if (visited.contains(node)) return;
        assertThat(visiting.add(node)).as("Cycle detected involving module %s", node).isTrue();
        for (String dep : graph.getOrDefault(node, Set.of())) {
            assertNoCycle(dep, graph, visiting, visited);
        }
        visiting.remove(node);
        visited.add(node);
    }

    private static List<ClassRefSummary> scanCompiledClasses(Path classesDir) throws IOException {
        List<ClassRefSummary> summaries = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(classesDir)) {
            for (Path classFile : walk.filter(p -> p.toString().endsWith(".class")).toList()) {
                try (InputStream in = Files.newInputStream(classFile)) {
                    ClassReader reader = new ClassReader(in);
                    Set<String> refs = new LinkedHashSet<>();
                    final String[] classNameHolder = new String[1];
                    final boolean[] filterHolder = new boolean[1];
                    reader.accept(new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public void visit(int version, int access, String name, String signature,
                                          String superName, String[] interfaces) {
                            classNameHolder[0] = name;
                            addInternal(superName);
                            if (superName != null && (superName.equals("org/springframework/web/filter/OncePerRequestFilter")
                                    || superName.equals("org/springframework/web/filter/GenericFilterBean"))) {
                                filterHolder[0] = true;
                            }
                            if (interfaces != null) {
                                for (String iface : interfaces) {
                                    addInternal(iface);
                                    if ("jakarta/servlet/Filter".equals(iface)) {
                                        filterHolder[0] = true;
                                    }
                                }
                            }
                        }

                        @Override
                        public FieldVisitor visitField(int access, String name, String descriptor,
                                                       String signature, Object value) {
                            addDescriptor(descriptor);
                            return null;
                        }

                        @Override
                        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                         String signature, String[] exceptions) {
                            addDescriptor(descriptor);
                            return new MethodVisitor(Opcodes.ASM9) {
                                @Override
                                public void visitTypeInsn(int opcode, String type) {
                                    addInternal(type);
                                }

                                @Override
                                public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                                    addInternal(owner);
                                    addDescriptor(fdesc);
                                }

                                @Override
                                public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                                    addInternal(owner);
                                    addDescriptor(mdesc);
                                }
                            };
                        }

                        private void addInternal(String internalName) {
                            if (internalName != null) {
                                refs.add(internalName);
                            }
                        }

                        private void addDescriptor(String desc) {
                            if (desc == null) return;
                            int idx = 0;
                            while ((idx = desc.indexOf('L', idx)) >= 0) {
                                int semi = desc.indexOf(';', idx + 1);
                                if (semi < 0) break;
                                refs.add(desc.substring(idx + 1, semi));
                                idx = semi + 1;
                            }
                        }
                    }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    summaries.add(new ClassRefSummary(classNameHolder[0], refs, filterHolder[0]));
                }
            }
        }
        return summaries;
    }

    private record ClassRefSummary(String className, Set<String> referencedInternalNames, boolean implementsServletFilter) {}
}
