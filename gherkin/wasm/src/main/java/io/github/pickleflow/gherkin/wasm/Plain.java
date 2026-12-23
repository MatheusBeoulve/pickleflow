package io.github.pickleflow.gherkin.wasm;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Plain Java values as JavaScript sees them, so everything but the conversion at the boundary runs and tests on the
 * JVM: an object is a {@code Map<String, ?>} keeping its key order, an array a {@link List}, a string a
 * {@link String}, a boolean a {@link Boolean}, a number an {@link Integer}, {@link Long} or {@link Double}, and
 * {@code null} or {@code undefined} is {@code null}. {@link JsData} converts between them and JavaScript values.
 *
 * <p>The readers check untrusted arguments, saying which property is wrong and how.</p>
 */
final class Plain {

    private Plain() {}

    /** @return a new object, keeping the order its properties are put in */
    static Map<String, @Nullable Object> object() {
        return new LinkedHashMap<>();
    }

    /** @return a JS array of {@code items}, each turned into a plain value by {@code mapper} */
    static <T> List<@Nullable Object> array(List<T> items, Function<T, @Nullable Object> mapper) {
        List<@Nullable Object> array = new ArrayList<>(items.size());
        for (T item : items) {
            array.add(mapper.apply(item));
        }
        return array;
    }

    static boolean isObject(@Nullable Object value) {
        return value instanceof Map<?, ?>;
    }

    static boolean isArray(@Nullable Object value) {
        return value instanceof List<?>;
    }

    /** @return {@code key} of {@code object}, or {@code null} when it is not an object or has no such value */
    static @Nullable Object property(@Nullable Object object, String key) {
        return object instanceof Map<?, ?> map ? map.get(key) : null;
    }

    static @Nullable String getString(@Nullable Object object, String key) {
        Object raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("Expected string for '" + key + "'");
        }
        return text;
    }

    static String requireString(@Nullable Object object, String key) {
        String value = getString(object, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required string property '" + key + "'");
        }
        return value;
    }

    static @Nullable Integer getInt(@Nullable Object object, String key) {
        Object raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException("Expected number for '" + key + "'");
        }
        Integer value = asInt(number);
        if (value == null) {
            throw new IllegalArgumentException("Expected integer for '" + key + "'");
        }
        return value;
    }

    static int requireInt(@Nullable Object object, String key) {
        Integer value = getInt(object, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required integer property '" + key + "'");
        }
        return value;
    }

    static boolean getBoolean(@Nullable Object object, String key, boolean defaultValue) {
        Object raw = property(object, key);
        if (raw == null) {
            return defaultValue;
        }
        if (!(raw instanceof Boolean bool)) {
            throw new IllegalArgumentException("Expected boolean for '" + key + "'");
        }
        return bool;
    }

    static @Nullable Map<?, ?> getObject(@Nullable Object object, String key) {
        Object raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected object for '" + key + "'");
        }
        return map;
    }

    /**
     * @param raw   the value read
     * @param label how a message names it, such as {@code 'cells'}
     * @return its strings
     * @throws IllegalArgumentException if it is not an array of strings
     */
    static List<String> asStringList(@Nullable Object raw, String label) {
        if (!(raw instanceof List<?> items)) {
            throw new IllegalArgumentException("Expected array of strings for " + label);
        }
        List<String> list = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            if (!(items.get(i) instanceof String text)) {
                throw new IllegalArgumentException("Expected string at " + label + "[" + i + "]");
            }
            list.add(text);
        }
        return list;
    }

    static @Nullable List<List<String>> getTable(@Nullable Object object, String key) {
        Object raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof List<?> rows)) {
            throw new IllegalArgumentException("Expected array of rows for '" + key + "'");
        }
        List<List<String>> table = new ArrayList<>(rows.size());
        for (int r = 0; r < rows.size(); r++) {
            table.add(readTableRow(rows.get(r), key, r));
        }
        return table;
    }

    private static List<String> readTableRow(@Nullable Object rawRow, String key, int rowIndex) {
        if (!(rawRow instanceof List<?> cells)) {
            throw new IllegalArgumentException("Expected array row at '" + key + "[" + rowIndex + "]'");
        }
        List<String> row = new ArrayList<>(cells.size());
        for (int c = 0; c < cells.size(); c++) {
            if (!(cells.get(c) instanceof String text)) {
                throw new IllegalArgumentException("Expected string cell at '" + key + "[" + rowIndex + "][" + c + "]'");
            }
            row.add(text);
        }
        return row;
    }

    /** @return {@code number} as an {@code int} when it is a whole number in range, else {@code null} */
    static @Nullable Integer asInt(Number number) {
        if (number instanceof Integer value) {
            return value;
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d) || d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            return null;
        }
        return (int) d;
    }
}
