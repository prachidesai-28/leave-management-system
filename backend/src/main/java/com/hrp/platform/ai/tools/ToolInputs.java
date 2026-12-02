package com.hrp.platform.ai.tools;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Strict validation helpers for model-produced tool input (treated as untrusted). */
public final class ToolInputs {
    private ToolInputs() {}

    public static final class InvalidToolInput extends RuntimeException {
        public InvalidToolInput(String message) { super(message); }
    }

    public static void onlyKeys(JsonNode input, Set<String> allowed) {
        if (input == null || !input.isObject()) throw new InvalidToolInput("Input must be a JSON object");
        for (Iterator<String> it = input.fieldNames(); it.hasNext(); ) {
            String f = it.next();
            if (!allowed.contains(f)) throw new InvalidToolInput("Unknown field: " + f);
        }
    }

    public static Optional<String> str(JsonNode in, String field, int maxLen) {
        JsonNode n = in.get(field);
        if (n == null || n.isNull()) return Optional.empty();
        if (!n.isTextual()) throw new InvalidToolInput(field + " must be a string");
        String v = n.asText().strip();
        if (v.isEmpty()) return Optional.empty();
        if (v.length() > maxLen) throw new InvalidToolInput(field + " is too long");
        return Optional.of(v);
    }

    public static String requiredStr(JsonNode in, String field, int maxLen) {
        return str(in, field, maxLen).orElseThrow(() -> new InvalidToolInput(field + " is required"));
    }

    public static Optional<LocalDate> date(JsonNode in, String field) {
        return str(in, field, 10).map(v -> {
            try {
                LocalDate d = LocalDate.parse(v);
                if (d.getYear() < 2000 || d.getYear() > 2100) throw new InvalidToolInput(field + " is out of range");
                return d;
            } catch (DateTimeParseException e) {
                throw new InvalidToolInput(field + " must be an ISO date (YYYY-MM-DD)");
            }
        });
    }

    public static <E extends Enum<E>> Optional<E> enumOf(JsonNode in, String field, Class<E> type) {
        return str(in, field, 40).map(v -> {
            try {
                return Enum.valueOf(type, v.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new InvalidToolInput(field + " must be one of " + Arrays.toString(type.getEnumConstants()));
            }
        });
    }

    public static Optional<String> oneOf(JsonNode in, String field, Collection<String> allowed) {
        return str(in, field, 80).map(v -> {
            if (!allowed.contains(v)) throw new InvalidToolInput(field + " must be one of " + allowed);
            return v;
        });
    }

    public static Optional<Integer> integer(JsonNode in, String field, int min, int max) {
        JsonNode n = in.get(field);
        if (n == null || n.isNull()) return Optional.empty();
        if (!n.canConvertToInt()) throw new InvalidToolInput(field + " must be an integer");
        int v = n.asInt();
        if (v < min || v > max) throw new InvalidToolInput(field + " must be between " + min + " and " + max);
        return Optional.of(v);
    }

    public static Optional<BigDecimal> decimal(JsonNode in, String field) {
        JsonNode n = in.get(field);
        if (n == null || n.isNull()) return Optional.empty();
        if (!n.isNumber()) throw new InvalidToolInput(field + " must be a number");
        return Optional.of(n.decimalValue());
    }

    public static Optional<Boolean> bool(JsonNode in, String field) {
        JsonNode n = in.get(field);
        if (n == null || n.isNull()) return Optional.empty();
        if (!n.isBoolean()) throw new InvalidToolInput(field + " must be true or false");
        return Optional.of(n.asBoolean());
    }

    /** Small helpers for building JSON Schemas. */
    public static Map<String, Object> schema(Map<String, Object> properties, String... required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        s.put("required", List.of(required));
        s.put("additionalProperties", false);
        return s;
    }

    public static Map<String, Object> string(String description) {
        return Map.of("type", "string", "description", description);
    }

    public static Map<String, Object> dateProp(String description) {
        return Map.of("type", "string", "description", description + " (ISO date YYYY-MM-DD)");
    }

    public static Map<String, Object> enumProp(String description, Collection<String> values) {
        return Map.of("type", "string", "description", description, "enum", List.copyOf(values));
    }

    public static Map<String, Object> integerProp(String description) {
        return Map.of("type", "integer", "description", description);
    }

    public static Map<String, Object> numberProp(String description) {
        return Map.of("type", "number", "description", description);
    }

    public static Map<String, Object> boolProp(String description) {
        return Map.of("type", "boolean", "description", description);
    }
}
