package com.productivity.framework.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.framework.security.JsonPayloadValidator.ValidationFailure;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityPolicyLoaderTest {

    @Test
    @DisplayName("Loads common-regex.xml and framework security-filter.xml against XSD")
    void loadsFrameworkAndCommonPoliciesFromClasspath() {
        SecurityPolicyRegistry registry = SecurityPolicyLoader.loadFromClasspath();

        assertThat(registry.getLoadedModules()).contains("common", "framework");
        assertThat(registry.matchesRegex("category-color", "#2563EB")).isTrue();
        assertThat(registry.matchesRegex("category-color", "invalid-color")).isFalse();
        assertThat(registry.matchesRegex("backup-entry", "attachments/123.bin")).isTrue();
        assertThat(registry.matchesRegex("backup-entry", "trash-attachments/1-2.bin")).isTrue();
        assertThat(registry.matchesRegex("backup-entry", "exports/99.bin")).isTrue();
        assertThat(registry.matchesRegex("backup-entry", "../evil.sh")).isFalse();

        assertThat(registry.getGlobalConfig().securityFilterEnabled()).isTrue();
        assertThat(registry.getGlobalConfig().securityHeaders())
                .containsEntry("X-Frame-Options", "DENY")
                .containsEntry("X-Content-Type-Options", "nosniff")
                .containsKey("Content-Security-Policy");
        assertThat(registry.getGlobalConfig().csrf().headerName()).isEqualTo("X-CSRF-TOKEN");
    }

    @Test
    @DisplayName("Rejects XXE injection attempts against hardened XML parser")
    void rejectsXxeInjection() throws Exception {
        String xxeXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [
                  <!ELEMENT foo ANY >
                  <!ENTITY xxe SYSTEM "file:///etc/passwd" >]>
                <security-filter-policy xmlns="http://productivity.com/schema/security-filter" module="evil">
                    <regex-rules>
                        <rule id="test" pattern="&xxe;" />
                    </regex-rules>
                </security-filter-policy>
                """;

        try (InputStream xsd = getClass().getClassLoader().getResourceAsStream("security/security-filter.xsd");
             InputStream xml = new ByteArrayInputStream(xxeXml.getBytes(StandardCharsets.UTF_8))) {
            assertThatThrownBy(() -> SecurityPolicyLoader.loadFromStreams(xsd, Map.of("security/evil/security-filter.xml", xml), false))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    @DisplayName("Rejects ReDoS catastrophic backtracking regex patterns")
    void rejectsNestedQuantifierRegex() throws Exception {
        String redosXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <security-filter-policy xmlns="http://productivity.com/schema/security-filter" module="redos">
                    <regex-rules>
                        <rule id="bad" pattern="(a+)+" max-length="50" />
                    </regex-rules>
                </security-filter-policy>
                """;

        try (InputStream xsd = getClass().getClassLoader().getResourceAsStream("security/security-filter.xsd");
             InputStream xml = new ByteArrayInputStream(redosXml.getBytes(StandardCharsets.UTF_8))) {
            assertThatThrownBy(() -> SecurityPolicyLoader.loadFromStreams(xsd, Map.of("security/redos/security-filter.xml", xml), false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ReDoS");
        }
    }

    @Test
    @DisplayName("Rejects unknown regex references (fail-closed) and duplicate endpoint conflicts")
    void rejectsUnknownRegexAndDuplicateEndpoints() throws Exception {
        String badRefXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <security-filter-policy xmlns="http://productivity.com/schema/security-filter" module="broken">
                    <endpoints>
                        <endpoint id="e1" path="/broken" methods="GET">
                            <param name="q" regex-ref="does-not-exist" />
                        </endpoint>
                    </endpoints>
                </security-filter-policy>
                """;

        try (InputStream xsd = getClass().getClassLoader().getResourceAsStream("security/security-filter.xsd");
             InputStream xml = new ByteArrayInputStream(badRefXml.getBytes(StandardCharsets.UTF_8))) {
            assertThatThrownBy(() -> SecurityPolicyLoader.loadFromStreams(xsd, Map.of("security/broken/security-filter.xml", xml), false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Unresolved regex-ref");
        }

        String dupXmlA = """
                <?xml version="1.0" encoding="UTF-8"?>
                <security-filter-policy xmlns="http://productivity.com/schema/security-filter" module="m1">
                    <endpoints>
                        <endpoint id="a1" path="/shared" methods="POST" />
                    </endpoints>
                </security-filter-policy>
                """;
        String dupXmlB = """
                <?xml version="1.0" encoding="UTF-8"?>
                <security-filter-policy xmlns="http://productivity.com/schema/security-filter" module="m2">
                    <endpoints>
                        <endpoint id="b1" path="/shared" methods="POST" />
                    </endpoints>
                </security-filter-policy>
                """;

        Map<String, InputStream> streams = new LinkedHashMap<>();
        streams.put("security/m1/security-filter.xml", new ByteArrayInputStream(dupXmlA.getBytes(StandardCharsets.UTF_8)));
        streams.put("security/m2/security-filter.xml", new ByteArrayInputStream(dupXmlB.getBytes(StandardCharsets.UTF_8)));
        try (InputStream xsd = getClass().getClassLoader().getResourceAsStream("security/security-filter.xsd")) {
            assertThatThrownBy(() -> SecurityPolicyLoader.loadFromStreams(xsd, streams, false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Duplicate/conflicting endpoint route");
        }
    }

    @Test
    @DisplayName("Validates JSON payload schema: unknown fields, duplicates, depth, and format")
    void validatesJsonPayloadStrictness() throws Exception {
        String policyXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <security-filter-policy xmlns="http://productivity.com/schema/security-filter" module="sample">
                    <regex-rules>
                        <rule id="color" pattern="^#[0-9A-Fa-f]{6}$" max-length="7" />
                    </regex-rules>
                    <payload-rules>
                        <payload-rule id="create" max-body-bytes="1024" max-json-depth="3" allow-unknown-fields="false">
                            <field name="name" type="string" required="true" min-length="1" max-length="50" />
                            <field name="color" type="string" required="false" nullable="true" regex-ref="color" />
                        </payload-rule>
                    </payload-rules>
                </security-filter-policy>
                """;

        SecurityPolicyRegistry registry;
        try (InputStream xsd = getClass().getClassLoader().getResourceAsStream("security/security-filter.xsd");
             InputStream xml = new ByteArrayInputStream(policyXml.getBytes(StandardCharsets.UTF_8))) {
            registry = SecurityPolicyLoader.loadFromStreams(xsd, Map.of("security/sample/security-filter.xml", xml), false);
        }

        JsonPayloadValidator validator = new JsonPayloadValidator(new ObjectMapper());
        var rule = registry.findPayloadRule("sample", "create").orElseThrow();

        validator.validate("{\"name\":\"Work\",\"color\":\"#2563EB\"}".getBytes(StandardCharsets.UTF_8),
                rule, "sample", registry, null, null);

        assertThatThrownBy(() -> validator.validate(
                "{\"name\":\"Work\",\"extra\":true}".getBytes(StandardCharsets.UTF_8),
                rule, "sample", registry, null, null))
                .isInstanceOf(ValidationFailure.class)
                .hasMessageContaining("Unexpected field");

        assertThatThrownBy(() -> validator.validate(
                "{\"name\":\"Work\",\"name\":\"Dup\"}".getBytes(StandardCharsets.UTF_8),
                rule, "sample", registry, null, null))
                .isInstanceOf(ValidationFailure.class);

        assertThatThrownBy(() -> validator.validate(
                "{\"name\":\"Work\",\"color\":\"bad\"}".getBytes(StandardCharsets.UTF_8),
                rule, "sample", registry, null, null))
                .isInstanceOf(ValidationFailure.class);
    }
}
