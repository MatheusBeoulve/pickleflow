package io.pickleflow.gherkin.wasm;

import io.pickleflow.gherkin.model.Word;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSObject;
import org.teavm.jso.core.JSArray;
import org.teavm.jso.core.JSBoolean;
import org.teavm.jso.core.JSMapLike;
import org.teavm.jso.core.JSNumber;
import org.teavm.jso.core.JSObjects;
import org.teavm.jso.core.JSString;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts between untrusted JavaScript objects/primitives and plain Java values used by {@link Vocabularies} and the
 * Wasm facade, with depth and size bounds so deeply nested or circular JS inputs never overflow the stack or memory.
 */
final class JsData {

    /**
     * How many values are converted before the rest become empty objects: one more than vocabulary data may hold, so
     * {@link Vocabularies#read} still counts too many and says so, instead of finding objects where values were.
     */
    private static final int MAX_TOTAL_NODES = Vocabularies.MAX_VALUES + 1;

    /** Sentinel for unsupported JS types (function, symbol, bigint) so {@link Vocabularies} reports WRONG_TYPE. */
    private static final UnsupportedValue UNSUPPORTED = new UnsupportedValue();

    private JsData() {}

    private static final class UnsupportedValue {}

    static JSMapLike<@Nullable JSObject> object() {
        return JSObjects.create();
    }

    static JSArray<@Nullable JSObject> array(int length) {
        return JSArray.create(length);
    }

    static void put(JSMapLike<@Nullable JSObject> target, String key, @Nullable String value) {
        target.set(key, value != null ? JSString.valueOf(value) : null);
    }

    static void put(JSMapLike<@Nullable JSObject> target, String key, int value) {
        target.set(key, JSNumber.valueOf(value));
    }

    static void put(JSMapLike<@Nullable JSObject> target, String key, double value) {
        target.set(key, JSNumber.valueOf(value));
    }

    static void put(JSMapLike<@Nullable JSObject> target, String key, boolean value) {
        target.set(key, JSBoolean.valueOf(value));
    }

    static void put(JSMapLike<@Nullable JSObject> target, String key, @Nullable JSObject value) {
        target.set(key, value);
    }

    static @Nullable Object fromJs(@Nullable JSObject value) {
        return fromJs(value, 1, new int[]{0});
    }

    private static @Nullable Object fromJs(@Nullable JSObject value, int depth, int[] seen) {
        if (value == null || JSObjects.isUndefined(value)) {
            return null;
        }
        if (depth > Vocabularies.MAX_DEPTH + 1 || ++seen[0] > MAX_TOTAL_NODES) {
            return Map.of();
        }
        String type = JSObjects.typeOf(value);
        return switch (type) {
            case "string" -> {
                JSString str = value.cast();
                yield str.stringValue();
            }
            case "boolean" -> {
                JSBoolean bool = value.cast();
                yield bool.booleanValue();
            }
            case "number" -> {
                JSNumber num = value.cast();
                yield toJavaNumber(num.doubleValue());
            }
            case "object" -> {
                if (JSArray.isArray(value)) {
                    JSArray<@Nullable JSObject> array = value.cast();
                    int limit = Math.min(array.getLength(), Vocabularies.MAX_ENTRIES + 1);
                    List<@Nullable Object> list = new ArrayList<>(limit);
                    for (int i = 0; i < limit; i++) {
                        list.add(fromJs(array.get(i), depth + 1, seen));
                    }
                    yield list;
                }
                String[] keys = JSObjects.keys(value);
                JSMapLike<@Nullable JSObject> jsMap = value.cast();
                int limit = Math.min(keys.length, Vocabularies.MAX_ENTRIES + 1);
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                for (int i = 0; i < limit; i++) {
                    String key = keys[i];
                    map.put(key, fromJs(jsMap.get(key), depth + 1, seen));
                }
                yield map;
            }
            default -> UNSUPPORTED;
        };
    }

    private static Number toJavaNumber(double value) {
        if (Double.isFinite(value) && value == Math.rint(value)) {
            if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
                return (int) value;
            }
            if (value >= -0x1.0p63 && value < 0x1.0p63) {
                return (long) value;
            }
        }
        return value;
    }

    static @Nullable JSObject toJs(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return JSString.valueOf(text);
        }
        if (value instanceof Boolean bool) {
            return JSBoolean.valueOf(bool);
        }
        if (value instanceof Character ch) {
            return JSString.valueOf(String.valueOf(ch));
        }
        if (value instanceof Number number) {
            return JSNumber.valueOf(number.doubleValue());
        }
        if (value instanceof Word word) {
            return JSString.valueOf(word.text());
        }
        if (value instanceof List<?> list) {
            JSArray<@Nullable JSObject> array = array(list.size());
            for (int i = 0; i < list.size(); i++) {
                array.set(i, toJs(list.get(i)));
            }
            return array;
        }
        if (value instanceof Map<?, ?> map) {
            JSMapLike<@Nullable JSObject> jsMap = object();
            map.forEach((key, entry) -> jsMap.set(String.valueOf(key), toJs(entry)));
            return jsMap;
        }
        return JSString.valueOf(value.toString());
    }

    static JSArray<@Nullable JSObject> toStringArray(List<String> items) {
        JSArray<@Nullable JSObject> array = array(items.size());
        for (int i = 0; i < items.size(); i++) {
            array.set(i, JSString.valueOf(items.get(i)));
        }
        return array;
    }

    static boolean isPlainObject(@Nullable JSObject value) {
        return value != null && !JSObjects.isUndefined(value)
                && "object".equals(JSObjects.typeOf(value)) && !JSArray.isArray(value);
    }

    static boolean isArray(@Nullable JSObject value) {
        return value != null && !JSObjects.isUndefined(value) && JSArray.isArray(value);
    }

    static @Nullable JSObject property(@Nullable JSObject object, String key) {
        if (object == null || !isPlainObject(object) || !JSObjects.hasProperty(object, key)) {
            return null;
        }
        JSMapLike<@Nullable JSObject> map = object.cast();
        JSObject raw = map.get(key);
        return (raw == null || JSObjects.isUndefined(raw)) ? null : raw;
    }

    static @Nullable String getString(@Nullable JSObject object, String key) {
        JSObject raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!"string".equals(JSObjects.typeOf(raw))) {
            throw new IllegalArgumentException("Expected string for '" + key + "'");
        }
        JSString str = raw.cast();
        return str.stringValue();
    }

    static String requireString(@Nullable JSObject object, String key) {
        String value = getString(object, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required string property '" + key + "'");
        }
        return value;
    }

    static @Nullable Integer getInt(@Nullable JSObject object, String key) {
        JSObject raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!"number".equals(JSObjects.typeOf(raw))) {
            throw new IllegalArgumentException("Expected number for '" + key + "'");
        }
        JSNumber num = raw.cast();
        double d = num.doubleValue();
        if (!Double.isFinite(d) || d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Expected integer for '" + key + "'");
        }
        return (int) d;
    }

    static int requireInt(@Nullable JSObject object, String key) {
        Integer value = getInt(object, key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required integer property '" + key + "'");
        }
        return value;
    }

    static boolean getBoolean(@Nullable JSObject object, String key, boolean defaultValue) {
        JSObject raw = property(object, key);
        if (raw == null) {
            return defaultValue;
        }
        if (!"boolean".equals(JSObjects.typeOf(raw))) {
            throw new IllegalArgumentException("Expected boolean for '" + key + "'");
        }
        JSBoolean bool = raw.cast();
        return bool.booleanValue();
    }

    static @Nullable JSObject getObject(@Nullable JSObject object, String key) {
        JSObject raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!isPlainObject(raw)) {
            throw new IllegalArgumentException("Expected object for '" + key + "'");
        }
        return raw;
    }

    static @Nullable List<String> getStringList(@Nullable JSObject object, String key) {
        JSObject raw = property(object, key);
        if (raw == null) {
            return null;
        }
        return asStringList(raw, "'" + key + "'");
    }

    static List<String> asStringList(@Nullable JSObject raw, String label) {
        if (raw == null || JSObjects.isUndefined(raw) || !JSArray.isArray(raw)) {
            throw new IllegalArgumentException("Expected array of strings for " + label);
        }
        JSArray<@Nullable JSObject> arr = raw.cast();
        List<String> list = new ArrayList<>(arr.getLength());
        for (int i = 0; i < arr.getLength(); i++) {
            JSObject item = arr.get(i);
            if (item == null || JSObjects.isUndefined(item) || !"string".equals(JSObjects.typeOf(item))) {
                throw new IllegalArgumentException("Expected string at " + label + "[" + i + "]");
            }
            JSString str = item.cast();
            list.add(str.stringValue());
        }
        return list;
    }

    static @Nullable List<List<String>> getTable(@Nullable JSObject object, String key) {
        JSObject raw = property(object, key);
        if (raw == null) {
            return null;
        }
        if (!JSArray.isArray(raw)) {
            throw new IllegalArgumentException("Expected array of rows for '" + key + "'");
        }
        JSArray<@Nullable JSObject> rows = raw.cast();
        List<List<String>> table = new ArrayList<>(rows.getLength());
        for (int r = 0; r < rows.getLength(); r++) {
            JSObject rowRaw = rows.get(r);
            if (rowRaw == null || JSObjects.isUndefined(rowRaw) || !JSArray.isArray(rowRaw)) {
                throw new IllegalArgumentException("Expected array row at '" + key + "[" + r + "]'");
            }
            JSArray<@Nullable JSObject> cells = rowRaw.cast();
            List<String> row = new ArrayList<>(cells.getLength());
            for (int c = 0; c < cells.getLength(); c++) {
                JSObject cell = cells.get(c);
                if (cell == null || JSObjects.isUndefined(cell) || !"string".equals(JSObjects.typeOf(cell))) {
                    throw new IllegalArgumentException("Expected string cell at '" + key + "[" + r + "][" + c + "]'");
                }
                JSString str = cell.cast();
                row.add(str.stringValue());
            }
            table.add(row);
        }
        return table;
    }
}
