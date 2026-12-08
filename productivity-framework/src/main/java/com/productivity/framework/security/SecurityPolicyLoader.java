package com.productivity.framework.security;

import com.productivity.framework.security.SecurityPolicyModel.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Loads, XSD-validates, and compiles all {@code security/<module>/security-filter.xml} descriptors
 * across packaged module JARs using strict XXE, depth, size, and ReDoS protections.
 */
public final class SecurityPolicyLoader {
    public static final String XSD_PATH = "classpath:security/security-filter.xsd";
    public static final String COMMON_REGEX_PATH = "classpath:security/common-regex.xml";
    public static final String MODULE_POLICIES_PATTERN = "classpath*:security/*/security-filter.xml";
    public static final int MAX_XML_BYTES = 1024 * 1024;
    public static final int MAX_XML_DEPTH = 16;
    public static final int MAX_REGEX_PATTERN_LENGTH = 1024;

    private static final Pattern NESTED_QUANTIFIER_CHECK =
            Pattern.compile("\\((?:[^()\\\\]|\\\\.)*[+*](?:[^()\\\\]|\\\\.)*\\)[+*?{]");

    private SecurityPolicyLoader() {}

    public static SecurityPolicyRegistry loadFromClasspath() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver(
                SecurityPolicyLoader.class.getClassLoader());
        try {
            Resource xsd = resolver.getResource(XSD_PATH);
            if (!xsd.exists()) {
                throw new IllegalStateException("Missing required security XSD: " + XSD_PATH);
            }
            Schema schema = compileSchema(xsd);

            List<Resource> resources = new ArrayList<>();
            Resource commonRegex = resolver.getResource(COMMON_REGEX_PATH);
            if (!commonRegex.exists()) {
                throw new IllegalStateException("Missing required common regex policy: " + COMMON_REGEX_PATH);
            }
            resources.add(commonRegex);

            Resource[] modulePolicies = resolver.getResources(MODULE_POLICIES_PATTERN);
            Arrays.sort(modulePolicies, Comparator.comparing(r -> {
                try {
                    return r.getURI().toString();
                } catch (IOException ex) {
                    return String.valueOf(r.getFilename());
                }
            }));
            resources.addAll(Arrays.asList(modulePolicies));
            return loadFromResources(schema, resources, true);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to load security policies: " + ex.getMessage(), ex);
        }
    }

    public static SecurityPolicyRegistry loadFromStreams(InputStream xsdStream, Map<String, InputStream> namedXmlStreams,
                                                         boolean requireCoreModules) {
        try {
            SchemaFactory schemaFactory = createHardenedSchemaFactory();
            Schema schema = schemaFactory.newSchema(new StreamSource(xsdStream));
            List<NamedDocument> docs = new ArrayList<>();
            for (Map.Entry<String, InputStream> entry : namedXmlStreams.entrySet()) {
                byte[] bytes = readBoundedBytes(entry.getValue(), entry.getKey());
                Document doc = parseAndValidate(schema, bytes, entry.getKey());
                docs.add(new NamedDocument(entry.getKey(), doc));
            }
            return compileDocuments(docs, requireCoreModules);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse security policy stream: " + ex.getMessage(), ex);
        }
    }

    private static SecurityPolicyRegistry loadFromResources(Schema schema, List<Resource> resources,
                                                            boolean requireCoreModules) throws Exception {
        List<NamedDocument> docs = new ArrayList<>();
        for (Resource resource : resources) {
            String sourceName = describeResource(resource);
            try (InputStream in = resource.getInputStream()) {
                byte[] bytes = readBoundedBytes(in, sourceName);
                Document doc = parseAndValidate(schema, bytes, sourceName);
                docs.add(new NamedDocument(sourceName, doc));
            }
        }
        return compileDocuments(docs, requireCoreModules);
    }

    private static Schema compileSchema(Resource xsd) throws IOException, SAXException {
        SchemaFactory schemaFactory = createHardenedSchemaFactory();
        try (InputStream in = xsd.getInputStream()) {
            byte[] bytes = readBoundedBytes(in, XSD_PATH);
            return schemaFactory.newSchema(new StreamSource(new ByteArrayInputStream(bytes)));
        }
    }

    private static SchemaFactory createHardenedSchemaFactory() throws SAXException {
        SchemaFactory schemaFactory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        schemaFactory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        schemaFactory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return schemaFactory;
    }

    static Document parseAndValidate(Schema schema, byte[] bytes, String sourceName) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);

        Document doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        doc.getDocumentElement().normalize();
        enforceMaxDepth(doc.getDocumentElement(), 1, sourceName);
        schema.newValidator().validate(new StreamSource(new ByteArrayInputStream(bytes)));
        return doc;
    }

    private static byte[] readBoundedBytes(InputStream in, String sourceName) throws IOException {
        byte[] bytes = in.readNBytes(MAX_XML_BYTES + 1);
        if (bytes.length > MAX_XML_BYTES) {
            throw new IllegalStateException("Security XML exceeds maximum allowed size (" + MAX_XML_BYTES + " bytes): " + sourceName);
        }
        return bytes;
    }

    private static void enforceMaxDepth(Node node, int depth, String sourceName) {
        if (depth > MAX_XML_DEPTH) {
            throw new IllegalStateException("Security XML exceeds maximum nesting depth (" + MAX_XML_DEPTH + "): " + sourceName);
        }
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                enforceMaxDepth(child, depth + 1, sourceName);
            }
        }
    }

    private static SecurityPolicyRegistry compileDocuments(List<NamedDocument> docs, boolean requireCoreModules) {
        Set<String> seenModules = new LinkedHashSet<>();
        Map<String, RegexRule> regexRules = new LinkedHashMap<>();
        Map<String, PayloadRule> payloadRules = new LinkedHashMap<>();
        Map<String, RateLimitRule> rateLimitRulesById = new LinkedHashMap<>();
        List<RateLimitRule> rateLimitRules = new ArrayList<>();
        List<EndpointPolicy> endpoints = new ArrayList<>();

        boolean securityFilterEnabled = true;
        Map<String, String> securityHeaders = new LinkedHashMap<>();
        Map<String, String> cacheControlPaths = new LinkedHashMap<>();
        CsrfConfig csrfConfig = new CsrfConfig(true, "X-CSRF-TOKEN", "_csrf", "XSRF-TOKEN",
                Set.of("GET", "HEAD", "OPTIONS", "TRACE"));
        RateLimitDefaults rateLimitDefaults = new RateLimitDefaults(true, 120, 60, 60, 60, 10_000, "Global default");

        for (NamedDocument named : docs) {
            Element root = named.doc().getDocumentElement();
            String module = root.getAttribute("module").strip();
            String pathModule = extractModuleFromPath(named.sourceName());
            if (pathModule != null && !pathModule.equals(module)) {
                throw new IllegalStateException("Module attribute '" + module + "' does not match path module '" + pathModule
                        + "' in " + named.sourceName());
            }
            if (!seenModules.add(module)) {
                throw new IllegalStateException("Duplicate security-filter.xml policy for module: " + module);
            }

            parseRegexRules(root, module, regexRules);
            parsePayloadRules(root, module, payloadRules);

            Element filterEl = firstDirectChild(root, "security-filter");
            if (filterEl != null) {
                if (!"framework".equals(module)) {
                    throw new IllegalStateException("Only 'framework' may define global <security-filter> settings; found in module: " + module);
                }
                if (filterEl.hasAttribute("enabled")) {
                    securityFilterEnabled = Boolean.parseBoolean(filterEl.getAttribute("enabled"));
                }
                Element headersEl = firstDirectChild(filterEl, "headers");
                if (headersEl != null) {
                    for (Element h : directChildren(headersEl, "header")) {
                        securityHeaders.put(h.getAttribute("name"), h.getAttribute("value"));
                    }
                }
                Element cacheEl = firstDirectChild(filterEl, "cache-control-paths");
                if (cacheEl != null) {
                    for (Element p : directChildren(cacheEl, "path")) {
                        cacheControlPaths.put(p.getAttribute("pattern"), p.getAttribute("value"));
                    }
                }
                Element csrfEl = firstDirectChild(filterEl, "csrf");
                if (csrfEl != null) {
                    boolean csrfEnabled = !csrfEl.hasAttribute("enabled") || Boolean.parseBoolean(csrfEl.getAttribute("enabled"));
                    String headerName = childTextOrDefault(csrfEl, "header-name", csrfConfig.headerName());
                    String paramName = childTextOrDefault(csrfEl, "param-name", csrfConfig.paramName());
                    String cookieName = childTextOrDefault(csrfEl, "cookie-name", csrfConfig.cookieName());
                    String safeMethodsRaw = childTextOrDefault(csrfEl, "safe-methods", "GET,HEAD,OPTIONS,TRACE");
                    Set<String> safeMethods = splitCsvUpper(safeMethodsRaw);
                    csrfConfig = new CsrfConfig(csrfEnabled, headerName, paramName, cookieName, safeMethods);
                }
            }

            Element rlEl = firstDirectChild(root, "rate-limiting");
            if (rlEl != null) {
                if (rlEl.hasAttribute("enabled") && !"framework".equals(module)) {
                    boolean moduleEnabled = Boolean.parseBoolean(rlEl.getAttribute("enabled"));
                    if (!moduleEnabled) {
                        throw new IllegalStateException("Feature module '" + module + "' cannot disable global rate limiting");
                    }
                }
                if ("framework".equals(module)) {
                    boolean rlEnabled = !rlEl.hasAttribute("enabled") || Boolean.parseBoolean(rlEl.getAttribute("enabled"));
                    Element defEl = firstDirectChild(rlEl, "defaults");
                    if (defEl != null) {
                        int limit = Integer.parseInt(defEl.getAttribute("limit"));
                        int window = Integer.parseInt(defEl.getAttribute("window-seconds"));
                        int anonLimit = defEl.hasAttribute("anonymous-limit") ? Integer.parseInt(defEl.getAttribute("anonymous-limit")) : Math.min(limit, 60);
                        int anonWindow = defEl.hasAttribute("anonymous-window-seconds") ? Integer.parseInt(defEl.getAttribute("anonymous-window-seconds")) : window;
                        int maxBuckets = defEl.hasAttribute("max-buckets") ? Integer.parseInt(defEl.getAttribute("max-buckets")) : 10_000;
                        String desc = defEl.getAttribute("description");
                        rateLimitDefaults = new RateLimitDefaults(rlEnabled, limit, window, anonLimit, anonWindow, maxBuckets, desc);
                    } else {
                        rateLimitDefaults = new RateLimitDefaults(rlEnabled, rateLimitDefaults.limit(),
                                rateLimitDefaults.windowSeconds(), rateLimitDefaults.anonymousLimit(),
                                rateLimitDefaults.anonymousWindowSeconds(), rateLimitDefaults.maxBuckets(),
                                rateLimitDefaults.description());
                    }
                } else if (firstDirectChild(rlEl, "defaults") != null) {
                    throw new IllegalStateException("Only 'framework' may define <rate-limiting><defaults>; found in module: " + module);
                }
                Element rulesEl = firstDirectChild(rlEl, "rules");
                if (rulesEl != null) {
                    for (Element r : directChildren(rulesEl, "rule")) {
                        String id = r.hasAttribute("id") ? qualifyId(module, r.getAttribute("id")) : null;
                        String path = r.getAttribute("path");
                        String method = r.hasAttribute("method") ? r.getAttribute("method").toUpperCase(Locale.ROOT) : "*";
                        int limit = Integer.parseInt(r.getAttribute("limit"));
                        int window = Integer.parseInt(r.getAttribute("window-seconds"));
                        String desc = r.getAttribute("description");
                        RateLimitRule rule = new RateLimitRule(id, module, path, method, limit, window, desc);
                        rateLimitRules.add(rule);
                        if (id != null && rateLimitRulesById.put(id, rule) != null) {
                            throw new IllegalStateException("Duplicate rate limit rule id: " + id);
                        }
                    }
                }
            }

            parseEndpoints(root, module, endpoints);
        }

        if (requireCoreModules) {
            if (!seenModules.contains("common")) {
                throw new IllegalStateException("Missing common regex module in security policies");
            }
            if (!seenModules.contains("framework")) {
                throw new IllegalStateException("Missing framework security-filter.xml policy");
            }
        }

        validateReferencesAndConflicts(regexRules, payloadRules, rateLimitRulesById, endpoints);

        GlobalSecurityConfig globalConfig = new GlobalSecurityConfig(
                securityFilterEnabled,
                Collections.unmodifiableMap(securityHeaders),
                Collections.unmodifiableMap(cacheControlPaths),
                csrfConfig,
                rateLimitDefaults
        );

        return new SecurityPolicyRegistry(
                seenModules,
                regexRules,
                payloadRules,
                rateLimitRulesById,
                rateLimitRules,
                endpoints,
                globalConfig
        );
    }

    private static void parseRegexRules(Element root, String module, Map<String, RegexRule> out) {
        Element regexEl = firstDirectChild(root, "regex-rules");
        if (regexEl == null) return;
        for (Element r : directChildren(regexEl, "rule")) {
            String id = r.getAttribute("id").strip();
            String rawPattern = r.getAttribute("pattern");
            String qualifiedId = qualifyId(module, id);
            if (rawPattern.length() > MAX_REGEX_PATTERN_LENGTH) {
                throw new IllegalStateException("Regex pattern exceeds max length for rule: " + qualifiedId);
            }
            assertSafeRegex(qualifiedId, rawPattern);
            Pattern compiled;
            try {
                compiled = Pattern.compile(rawPattern);
            } catch (PatternSyntaxException ex) {
                throw new IllegalStateException("Invalid regex pattern for rule '" + qualifiedId + "': " + ex.getMessage(), ex);
            }
            Integer maxLength = r.hasAttribute("max-length") ? Integer.valueOf(r.getAttribute("max-length")) : null;
            RegexMode mode = r.hasAttribute("mode") && "search".equalsIgnoreCase(r.getAttribute("mode"))
                    ? RegexMode.SEARCH : RegexMode.FULL;
            String desc = r.getAttribute("description");
            RegexRule rule = new RegexRule(qualifiedId, module, id, compiled, rawPattern, maxLength, mode, desc);
            if (out.put(qualifiedId, rule) != null) {
                throw new IllegalStateException("Duplicate regex rule id: " + qualifiedId);
            }
        }
    }

    private static void parsePayloadRules(Element root, String module, Map<String, PayloadRule> out) {
        Element payloadsEl = firstDirectChild(root, "payload-rules");
        if (payloadsEl == null) return;
        for (Element pr : directChildren(payloadsEl, "payload-rule")) {
            String id = pr.getAttribute("id").strip();
            String qualifiedId = qualifyId(module, id);
            long maxBodyBytes = pr.hasAttribute("max-body-bytes") ? Long.parseLong(pr.getAttribute("max-body-bytes")) : 65_536L;
            int maxJsonDepth = pr.hasAttribute("max-json-depth") ? Integer.parseInt(pr.getAttribute("max-json-depth")) : 8;
            boolean allowUnknown = pr.hasAttribute("allow-unknown-fields") && Boolean.parseBoolean(pr.getAttribute("allow-unknown-fields"));
            boolean rejectDuplicateKeys = !pr.hasAttribute("reject-duplicate-keys") || Boolean.parseBoolean(pr.getAttribute("reject-duplicate-keys"));

            Map<String, PayloadFieldRule> fields = new LinkedHashMap<>();
            for (Element f : directChildren(pr, "field")) {
                String name = f.getAttribute("name").strip();
                FieldType type = FieldType.valueOf(f.getAttribute("type").strip().toUpperCase(Locale.ROOT));
                boolean required = f.hasAttribute("required") && Boolean.parseBoolean(f.getAttribute("required"));
                boolean nullable = !f.hasAttribute("nullable") || Boolean.parseBoolean(f.getAttribute("nullable"));
                Integer minLen = f.hasAttribute("min-length") ? Integer.valueOf(f.getAttribute("min-length")) : null;
                Integer maxLen = f.hasAttribute("max-length") ? Integer.valueOf(f.getAttribute("max-length")) : null;
                Long min = f.hasAttribute("min") ? Long.valueOf(f.getAttribute("min")) : null;
                Long max = f.hasAttribute("max") ? Long.valueOf(f.getAttribute("max")) : null;
                Integer maxItems = f.hasAttribute("max-items") ? Integer.valueOf(f.getAttribute("max-items")) : null;
                String regexRef = f.hasAttribute("regex-ref") ? resolveRef(module, f.getAttribute("regex-ref")) : null;
                Set<String> enums = f.hasAttribute("enum") ? splitCsv(f.getAttribute("enum")) : Set.of();
                PayloadFieldRule fieldRule = new PayloadFieldRule(
                        name, type, required, nullable, minLen, maxLen, min, max, maxItems, regexRef, enums);
                if (fields.put(name, fieldRule) != null) {
                    throw new IllegalStateException("Duplicate field '" + name + "' in payload rule: " + qualifiedId);
                }
            }
            PayloadRule rule = new PayloadRule(qualifiedId, maxBodyBytes, maxJsonDepth, allowUnknown, rejectDuplicateKeys,
                    Collections.unmodifiableMap(fields));
            if (out.put(qualifiedId, rule) != null) {
                throw new IllegalStateException("Duplicate payload rule id: " + qualifiedId);
            }
        }
    }

    private static void parseEndpoints(Element root, String module, List<EndpointPolicy> out) {
        Element endpointsEl = firstDirectChild(root, "endpoints");
        if (endpointsEl == null) return;
        for (Element ep : directChildren(endpointsEl, "endpoint")) {
            String id = ep.getAttribute("id").strip();
            String qualifiedId = qualifyId(module, id);
            String path = ep.getAttribute("path").strip();
            Set<String> methods = splitCsvUpper(ep.getAttribute("methods"));
            if (methods.isEmpty()) {
                throw new IllegalStateException("Endpoint '" + qualifiedId + "' must declare at least one HTTP method");
            }
            AuthMode auth = ep.hasAttribute("auth") && "public".equalsIgnoreCase(ep.getAttribute("auth"))
                    ? AuthMode.PUBLIC : AuthMode.REQUIRED;
            boolean workspaceRequired = !ep.hasAttribute("workspace-required") || Boolean.parseBoolean(ep.getAttribute("workspace-required"));
            boolean localOnly = ep.hasAttribute("local-only") && Boolean.parseBoolean(ep.getAttribute("local-only"));
            CsrfMode csrf = ep.hasAttribute("csrf") && "exempt".equalsIgnoreCase(ep.getAttribute("csrf"))
                    ? CsrfMode.EXEMPT : CsrfMode.REQUIRED;
            Set<String> contentTypes = ep.hasAttribute("content-types") ? splitCsvLower(ep.getAttribute("content-types")) : Set.of();
            Long maxBodyBytes = ep.hasAttribute("max-body-bytes") ? Long.valueOf(ep.getAttribute("max-body-bytes")) : null;
            Integer maxJsonDepth = ep.hasAttribute("max-json-depth") ? Integer.valueOf(ep.getAttribute("max-json-depth")) : null;
            Boolean allowUnknownFields = ep.hasAttribute("allow-unknown-fields") ? Boolean.valueOf(ep.getAttribute("allow-unknown-fields")) : null;
            String payloadRuleRef = ep.hasAttribute("payload-rule-ref") ? resolveRef(module, ep.getAttribute("payload-rule-ref")) : null;
            String rateLimitRef = ep.hasAttribute("rate-limit-ref") ? resolveRef(module, ep.getAttribute("rate-limit-ref")) : null;
            String cacheControl = ep.hasAttribute("cache-control") ? ep.getAttribute("cache-control").strip() : null;
            Integer concurrencyLimit = ep.hasAttribute("concurrency-limit") ? Integer.valueOf(ep.getAttribute("concurrency-limit")) : null;
            String description = ep.getAttribute("description");

            Map<String, PathVarRule> pathVars = new LinkedHashMap<>();
            for (Element pv : directChildren(ep, "path-var")) {
                String name = pv.getAttribute("name").strip();
                String regexRef = resolveRef(module, pv.getAttribute("regex-ref"));
                int maxLen = pv.hasAttribute("max-length") ? Integer.parseInt(pv.getAttribute("max-length")) : 64;
                pathVars.put(name, new PathVarRule(name, regexRef, maxLen));
            }
            Map<String, ParamRule> params = new LinkedHashMap<>();
            for (Element p : directChildren(ep, "param")) {
                String name = p.getAttribute("name").strip();
                boolean required = p.hasAttribute("required") && Boolean.parseBoolean(p.getAttribute("required"));
                String regexRef = p.hasAttribute("regex-ref") ? resolveRef(module, p.getAttribute("regex-ref")) : null;
                Integer maxLen = p.hasAttribute("max-length") ? Integer.valueOf(p.getAttribute("max-length")) : null;
                boolean allowMultiple = p.hasAttribute("allow-multiple") && Boolean.parseBoolean(p.getAttribute("allow-multiple"));
                params.put(name, new ParamRule(name, required, regexRef, maxLen, allowMultiple));
            }
            List<HeaderRule> headers = new ArrayList<>();
            for (Element h : directChildren(ep, "header")) {
                String name = h.getAttribute("name").strip();
                boolean required = h.hasAttribute("required") && Boolean.parseBoolean(h.getAttribute("required"));
                String regexRef = h.hasAttribute("regex-ref") ? resolveRef(module, h.getAttribute("regex-ref")) : null;
                int maxLen = h.hasAttribute("max-length") ? Integer.parseInt(h.getAttribute("max-length")) : 256;
                headers.add(new HeaderRule(name, required, regexRef, maxLen));
            }

            out.add(new EndpointPolicy(
                    qualifiedId, module, id, path, Collections.unmodifiableSet(methods),
                    auth, workspaceRequired, localOnly, csrf, contentTypes,
                    maxBodyBytes, maxJsonDepth, allowUnknownFields,
                    payloadRuleRef, rateLimitRef, cacheControl, concurrencyLimit, description,
                    Collections.unmodifiableMap(pathVars),
                    Collections.unmodifiableMap(params),
                    Collections.unmodifiableList(headers)
            ));
        }
    }

    private static void validateReferencesAndConflicts(
            Map<String, RegexRule> regexRules,
            Map<String, PayloadRule> payloadRules,
            Map<String, RateLimitRule> rateLimitRulesById,
            List<EndpointPolicy> endpoints) {

        for (PayloadRule pr : payloadRules.values()) {
            for (PayloadFieldRule field : pr.fields().values()) {
                if (field.regexRef() != null) {
                    resolveExistingRegex(regexRules, pr.qualifiedId().substring(0, pr.qualifiedId().indexOf(':')), field.regexRef(),
                            "payload rule " + pr.qualifiedId() + " field " + field.name());
                }
            }
        }

        Set<String> endpointIds = new HashSet<>();
        Map<String, String> routeOwners = new LinkedHashMap<>();
        for (EndpointPolicy ep : endpoints) {
            if (!endpointIds.add(ep.qualifiedId())) {
                throw new IllegalStateException("Duplicate endpoint id: " + ep.qualifiedId());
            }
            if (ep.payloadRuleRef() != null) {
                String resolved = resolveQualifiedKey(payloadRules, ep.module(), ep.payloadRuleRef());
                if (resolved == null) {
                    throw new IllegalStateException("Unresolved payload-rule-ref '" + ep.payloadRuleRef() + "' on endpoint " + ep.qualifiedId());
                }
            }
            if (ep.rateLimitRef() != null) {
                String resolved = resolveQualifiedKey(rateLimitRulesById, ep.module(), ep.rateLimitRef());
                if (resolved == null) {
                    throw new IllegalStateException("Unresolved rate-limit-ref '" + ep.rateLimitRef() + "' on endpoint " + ep.qualifiedId());
                }
            }
            for (PathVarRule pv : ep.pathVars().values()) {
                resolveExistingRegex(regexRules, ep.module(), pv.regexRef(), "endpoint " + ep.qualifiedId() + " path-var " + pv.name());
            }
            for (ParamRule p : ep.params().values()) {
                if (p.regexRef() != null) {
                    resolveExistingRegex(regexRules, ep.module(), p.regexRef(), "endpoint " + ep.qualifiedId() + " param " + p.name());
                }
            }
            for (HeaderRule h : ep.headers()) {
                if (h.regexRef() != null) {
                    resolveExistingRegex(regexRules, ep.module(), h.regexRef(), "endpoint " + ep.qualifiedId() + " header " + h.name());
                }
            }
            for (String method : ep.methods()) {
                String routeKey = method + " " + ep.path();
                String existingOwner = routeOwners.put(routeKey, ep.qualifiedId());
                if (existingOwner != null) {
                    throw new IllegalStateException("Duplicate/conflicting endpoint route '" + routeKey + "' declared by "
                            + existingOwner + " and " + ep.qualifiedId());
                }
            }
        }
    }

    static String resolveQualifiedKey(Map<String, ?> map, String module, String ref) {
        if (ref == null || ref.isBlank()) return null;
        if (map.containsKey(ref)) return ref;
        if (!ref.contains(":")) {
            String local = module + ":" + ref;
            if (map.containsKey(local)) return local;
            String common = "common:" + ref;
            if (map.containsKey(common)) return common;
        }
        return null;
    }

    private static void resolveExistingRegex(Map<String, RegexRule> regexRules, String module, String ref, String context) {
        if (resolveQualifiedKey(regexRules, module, ref) == null) {
            throw new IllegalStateException("Unresolved regex-ref '" + ref + "' in " + context);
        }
    }

    static void assertSafeRegex(String ruleId, String pattern) {
        if (pattern == null || pattern.isBlank()) {
            throw new IllegalStateException("Regex pattern must not be blank for rule: " + ruleId);
        }
        if (NESTED_QUANTIFIER_CHECK.matcher(pattern).find()) {
            throw new IllegalStateException("Potentially catastrophic ReDoS nested quantifier detected in rule '" + ruleId + "': " + pattern);
        }
    }

    private static String qualifyId(String module, String id) {
        return id.contains(":") ? id : module + ":" + id;
    }

    private static String resolveRef(String module, String ref) {
        String trimmed = ref.strip();
        return trimmed.contains(":") ? trimmed : trimmed;
    }

    private static String extractModuleFromPath(String sourceName) {
        Matcher m = Pattern.compile("security/([a-z0-9\\-]+)/security-filter\\.xml$").matcher(sourceName);
        return m.find() ? m.group(1) : null;
    }

    private static String describeResource(Resource resource) {
        try {
            return resource.getURI().toString();
        } catch (IOException ex) {
            return String.valueOf(resource.getDescription());
        }
    }

    private static Element firstDirectChild(Element parent, String tag) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && tag.equals(n.getLocalName())) {
                return (Element) n;
            }
        }
        return null;
    }

    private static List<Element> directChildren(Element parent, String tag) {
        List<Element> result = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && tag.equals(n.getLocalName())) {
                result.add((Element) n);
            }
        }
        return result;
    }

    private static String childTextOrDefault(Element parent, String tag, String fallback) {
        Element el = firstDirectChild(parent, tag);
        if (el == null) return fallback;
        String text = el.getTextContent();
        return text == null || text.isBlank() ? fallback : text.strip();
    }

    private static Set<String> splitCsv(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        Set<String> set = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String trimmed = part.strip();
            if (!trimmed.isEmpty()) set.add(trimmed);
        }
        return Collections.unmodifiableSet(set);
    }

    private static Set<String> splitCsvUpper(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        Set<String> set = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String trimmed = part.strip().toUpperCase(Locale.ROOT);
            if (!trimmed.isEmpty()) set.add(trimmed);
        }
        return Collections.unmodifiableSet(set);
    }

    private static Set<String> splitCsvLower(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        Set<String> set = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String trimmed = part.strip().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) set.add(trimmed);
        }
        return Collections.unmodifiableSet(set);
    }

    private record NamedDocument(String sourceName, Document doc) {}
}
