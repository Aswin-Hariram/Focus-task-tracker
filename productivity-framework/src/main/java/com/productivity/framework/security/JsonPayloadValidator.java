package com.productivity.framework.security;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.productivity.framework.security.SecurityPolicyModel.FieldType;
import com.productivity.framework.security.SecurityPolicyModel.PayloadFieldRule;
import com.productivity.framework.security.SecurityPolicyModel.PayloadRule;
import java.io.IOException;
import java.util.Iterator;
import java.util.Map;

/**
 * Strict pre-controller JSON validator enforcing size, depth, duplicate-key rejection,
 * unknown-field rejection, type checks, numeric/length bounds, enums, and regex rules.
 */
public final class JsonPayloadValidator {
    private static final JsonFactory STRICT_FACTORY = JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private final ObjectMapper objectMapper;

    public JsonPayloadValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy();
    }

    public void validate(byte[] bodyBytes, PayloadRule rule, String module, SecurityPolicyRegistry registry,
                         Integer overrideMaxDepth, Boolean overrideAllowUnknown) throws ValidationFailure {
        if (bodyBytes.length == 0) {
            throw new ValidationFailure("Request body must not be empty");
        }
        int maxDepth = overrideMaxDepth != null ? overrideMaxDepth : (rule != null ? rule.maxJsonDepth() : 8);
        boolean rejectDuplicates = rule == null || rule.rejectDuplicateKeys();
        boolean allowUnknown = overrideAllowUnknown != null ? overrideAllowUnknown
                : (rule != null && rule.allowUnknownFields());

        try {
            JsonFactory factory = rejectDuplicates ? STRICT_FACTORY : objectMapper.getFactory();
            try (JsonParser depthParser = factory.createParser(bodyBytes)) {
                int depth = 0;
                JsonToken token;
                while ((token = depthParser.nextToken()) != null) {
                    if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
                        depth++;
                        if (depth > maxDepth) {
                            throw new ValidationFailure("JSON payload exceeds maximum nesting depth of " + maxDepth);
                        }
                    } else if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) {
                        depth--;
                    }
                }
            }
            JsonNode root;
            try (JsonParser treeParser = factory.createParser(bodyBytes)) {
                root = objectMapper.readTree(treeParser);
                if (treeParser.nextToken() != null) {
                    throw new ValidationFailure("Trailing content after JSON payload is not allowed");
                }
            }
            if (root == null || !root.isObject()) {
                throw new ValidationFailure("JSON payload must be a JSON object");
            }
            if (rule != null) {
                validateObject((ObjectNode) root, rule, module, registry, allowUnknown);
            }
        } catch (ValidationFailure vf) {
            throw vf;
        } catch (IOException ex) {
            throw new ValidationFailure("Malformed JSON payload");
        }
    }

    private void validateObject(ObjectNode root, PayloadRule rule, String module,
                                SecurityPolicyRegistry registry, boolean allowUnknown) throws ValidationFailure {
        if (!allowUnknown) {
            Iterator<String> names = root.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (!rule.fields().containsKey(name)) {
                    throw new ValidationFailure("Unexpected field in payload: " + name);
                }
            }
        }
        for (Map.Entry<String, PayloadFieldRule> entry : rule.fields().entrySet()) {
            PayloadFieldRule fieldRule = entry.getValue();
            JsonNode value = root.get(fieldRule.name());
            if (value == null || value.isMissingNode()) {
                if (fieldRule.required()) {
                    throw new ValidationFailure("Missing required field: " + fieldRule.name());
                }
                continue;
            }
            if (value.isNull()) {
                if (!fieldRule.nullable() || fieldRule.required()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must not be null");
                }
                continue;
            }
            validateFieldValue(value, fieldRule, module, registry);
        }
    }

    private void validateFieldValue(JsonNode value, PayloadFieldRule fieldRule, String module,
                                    SecurityPolicyRegistry registry) throws ValidationFailure {
        switch (fieldRule.type()) {
            case STRING -> {
                if (!value.isTextual()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must be a string");
                }
                String text = value.asText();
                if (fieldRule.minLength() != null && text.length() < fieldRule.minLength()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' is shorter than minimum length");
                }
                if (fieldRule.maxLength() != null && text.length() > fieldRule.maxLength()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' exceeds maximum length");
                }
                if (!fieldRule.enumValues().isEmpty() && !fieldRule.enumValues().contains(text)) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' has unsupported value");
                }
                if (fieldRule.regexRef() != null && !registry.matchesRegex(module, fieldRule.regexRef(), text)) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' does not match required format");
                }
            }
            case BOOLEAN -> {
                if (!value.isBoolean()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must be a boolean");
                }
            }
            case INTEGER -> {
                if (!value.isIntegralNumber()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must be an integer");
                }
                long num = value.asLong();
                if (fieldRule.min() != null && num < fieldRule.min()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' is below minimum value");
                }
                if (fieldRule.max() != null && num > fieldRule.max()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' exceeds maximum value");
                }
            }
            case NUMBER -> {
                if (!value.isNumber()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must be a number");
                }
                double num = value.asDouble();
                if (fieldRule.min() != null && num < fieldRule.min()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' is below minimum value");
                }
                if (fieldRule.max() != null && num > fieldRule.max()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' exceeds maximum value");
                }
            }
            case OBJECT -> {
                if (!value.isObject()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must be an object");
                }
            }
            case ARRAY -> {
                if (!value.isArray()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' must be an array");
                }
                ArrayNode array = (ArrayNode) value;
                if (fieldRule.maxItems() != null && array.size() > fieldRule.maxItems()) {
                    throw new ValidationFailure("Field '" + fieldRule.name() + "' exceeds maximum item count");
                }
            }
        }
    }

    public static final class ValidationFailure extends Exception {
        public ValidationFailure(String message) {
            super(message);
        }
    }
}
