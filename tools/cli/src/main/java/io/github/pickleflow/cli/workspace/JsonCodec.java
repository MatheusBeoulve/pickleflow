package io.github.pickleflow.cli.workspace;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.stream.JsonGenerator;
import org.jspecify.annotations.Nullable;

import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts between JSON text and plain Java data ({@link Map}, {@link List}, {@link String}, {@link Number},
 * {@link Boolean}, and {@code null}).
 */
public final class JsonCodec {

    private JsonCodec() {}

    /**
     * Parses JSON text into plain Java objects.
     *
     * @param json JSON text
     * @return parsed plain value
     */
    public static @Nullable Object parse(String json) {
        try (JsonReader reader = Json.createReader(new StringReader(json))) {
            return toPlain(reader.readValue());
        }
    }

    /**
     * Parses a JSON object into a string-keyed map.
     *
     * @param json JSON object text
     * @return parsed map
     * @throws IllegalArgumentException if the root JSON value is not an object
     */
    @SuppressWarnings("unchecked")
    public static Map<String, @Nullable Object> parseObject(String json) {
        Object parsed = parse(json);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected a JSON object");
        }
        return (Map<String, @Nullable Object>) map;
    }

    /**
     * Serializes plain Java data to compact single-line JSON.
     *
     * @param value plain value to serialize
     * @return compact JSON string
     */
    public static String toJson(@Nullable Object value) {
        StringWriter out = new StringWriter(256);
        try (JsonGenerator generator = Json.createGenerator(out)) {
            writeRoot(value, generator);
        }
        return out.toString();
    }

    private static void writeRoot(@Nullable Object value, JsonGenerator generator) {
        if (value == null) {
            generator.writeStartObject();
            generator.writeNull("value");
            generator.writeEnd();
            return;
        }
        switch (value) {
            case Map<?, ?> map -> {
                generator.writeStartObject();
                writeEntries(map, generator);
                generator.writeEnd();
            }
            case List<?> list -> {
                generator.writeStartArray();
                writeElements(list, generator);
                generator.writeEnd();
            }
            default -> {
                generator.writeStartObject();
                writeField("value", value, generator);
                generator.writeEnd();
            }
        }
    }

    private static void writeEntries(Map<?, ?> map, JsonGenerator generator) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            writeField(String.valueOf(entry.getKey()), entry.getValue(), generator);
        }
    }

    private static void writeField(String key, @Nullable Object value, JsonGenerator generator) {
        if (value == null) {
            generator.writeNull(key);
            return;
        }
        switch (value) {
            case Map<?, ?> map -> {
                generator.writeStartObject(key);
                writeEntries(map, generator);
                generator.writeEnd();
            }
            case List<?> list -> {
                generator.writeStartArray(key);
                writeElements(list, generator);
                generator.writeEnd();
            }
            case String text -> generator.write(key, text);
            case Boolean flag -> generator.write(key, flag.booleanValue());
            case Integer number -> generator.write(key, number.intValue());
            case Long number -> generator.write(key, number.longValue());
            case BigInteger number -> generator.write(key, number);
            case BigDecimal number -> generator.write(key, number);
            case Double number -> generator.write(key, number.doubleValue());
            case Float number -> generator.write(key, number.doubleValue());
            case Number number -> generator.write(key, number.longValue());
            default -> generator.write(key, text(value));
        }
    }

    private static void writeElements(List<? extends @Nullable Object> list, JsonGenerator generator) {
        for (Object item : list) {
            if (item == null) {
                generator.writeNull();
                continue;
            }
            switch (item) {
                case Map<?, ?> map -> {
                    generator.writeStartObject();
                    writeEntries(map, generator);
                    generator.writeEnd();
                }
                case List<?> nested -> {
                    generator.writeStartArray();
                    writeElements(nested, generator);
                    generator.writeEnd();
                }
                case String text -> generator.write(text);
                case Boolean flag -> generator.write(flag.booleanValue());
                case Integer number -> generator.write(number.intValue());
                case Long number -> generator.write(number.longValue());
                case BigInteger number -> generator.write(number);
                case BigDecimal number -> generator.write(number);
                case Double number -> generator.write(number.doubleValue());
                case Float number -> generator.write(number.doubleValue());
                case Number number -> generator.write(number.longValue());
                default -> generator.write(text(item));
            }
        }
    }

    private static @Nullable Object toPlain(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                ((JsonObject) value).forEach((key, item) -> map.put(key, toPlain(item)));
                yield map;
            }
            case ARRAY -> {
                List<@Nullable Object> list = new ArrayList<>();
                for (JsonValue item : (JsonArray) value) {
                    list.add(toPlain(item));
                }
                yield list;
            }
            case STRING -> ((JsonString) value).getString();
            case NUMBER -> {
                JsonNumber number = (JsonNumber) value;
                yield number.isIntegral() ? (Object) number.longValueExact() : number.bigDecimalValue();
            }
            case TRUE -> true;
            case FALSE -> false;
            case NULL -> null;
        };
    }

    /** A value with no JSON form of its own, written as its text: {@link JsonGenerator} takes no plain object. */
    private static String text(Object value) {
        return value.toString();
    }
}
