package io.github.pickleflow.gherkin.wasm;

import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;
import org.teavm.jso.JSBody;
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
 * Converts between JavaScript values and the {@link Plain} values the rest of this module works with: the only class
 * besides the exported ones that touches JavaScript. Reading untrusted values is bounded in depth and size, so deeply
 * nested or circular inputs never overflow the stack or memory.
 */
final class JsData {

    /**
     * How many values vocabulary data is read to before the rest become empty objects: one more than it may hold, so
     * {@link Vocabularies#read} still counts too many and says so, instead of finding objects where values were.
     */
    private static final int MAX_VOCABULARY_VALUES = Vocabularies.MAX_VALUES + 1;

    /** How deep an argument may nest. */
    private static final int MAX_ARGUMENT_DEPTH = 64;

    /** How many values an argument may hold in all. */
    private static final int MAX_ARGUMENT_VALUES = Vocabularies.MAX_VALUES;

    /** Sentinel for unsupported JS types (function, symbol, bigint) so {@link Vocabularies} reports WRONG_TYPE. */
    private static final UnsupportedValue UNSUPPORTED = new UnsupportedValue();

    private JsData() {}

    private static final class UnsupportedValue {}

    /**
     * Reads vocabulary data, past its limits only as far as {@link Vocabularies#read} needs to report them.
     *
     * @param value vocabulary data from {@code JSON.parse}
     * @return its plain value
     */
    static @Nullable Object vocabulary(@Nullable JSObject value) {
        return read(value, 1, new int[]{0}, true);
    }

    /**
     * Reads an argument of an exported method.
     *
     * @param value the argument
     * @return its plain value
     * @throws IllegalArgumentException if it nests deeper or holds more than an argument may, as a cycle does
     */
    static @Nullable Object argument(@Nullable JSObject value) {
        return read(value, 1, new int[]{0}, false);
    }

    private static @Nullable Object read(@Nullable JSObject value, int depth, int[] seen, boolean vocabulary) {
        if (value == null || JSObjects.isUndefined(value)) {
            return null;
        }
        if (vocabulary) {
            if (depth > Vocabularies.MAX_DEPTH + 1 || ++seen[0] > MAX_VOCABULARY_VALUES) {
                return Map.of();
            }
        } else if (depth > MAX_ARGUMENT_DEPTH || ++seen[0] > MAX_ARGUMENT_VALUES) {
            throw new IllegalArgumentException("Argument nests too deeply or holds too many values");
        }
        return switch (JSObjects.typeOf(value)) {
            case "string" -> {
                JSString text = (JSString) value;
                yield text.stringValue();
            }
            case "boolean" -> {
                JSBoolean bool = (JSBoolean) value;
                yield bool.booleanValue();
            }
            case "number" -> {
                JSNumber number = (JSNumber) value;
                yield number(number.doubleValue());
            }
            case "object" -> {
                if (JSArray.isArray(value)) {
                    @SuppressWarnings("unchecked") // a JS array holds any value
                    JSArray<@Nullable JSObject> array = (JSArray<@Nullable JSObject>) value;
                    int limit = vocabulary ? Math.min(array.getLength(), Vocabularies.MAX_ENTRIES + 1)
                            : array.getLength();
                    List<@Nullable Object> list = new ArrayList<>(limit);
                    for (int i = 0; i < limit; i++) {
                        list.add(read(array.get(i), depth + 1, seen, vocabulary));
                    }
                    yield list;
                }
                String[] keys = JSObjects.keys(value);
                @SuppressWarnings("unchecked") // a JS object holds any value
                JSMapLike<@Nullable JSObject> object = (JSMapLike<@Nullable JSObject>) value;
                int limit = vocabulary ? Math.min(keys.length, Vocabularies.MAX_ENTRIES + 1) : keys.length;
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                for (int i = 0; i < limit; i++) {
                    map.put(keys[i], read(object.get(keys[i]), depth + 1, seen, vocabulary));
                }
                yield map;
            }
            default -> UNSUPPORTED;
        };
    }

    /** A JS number as Java sees it: a whole number as an {@code int} or {@code long} when it fits. */
    private static Number number(double value) {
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

    /**
     * @param value a plain value
     * @return it in JavaScript: anything not plain, such as a {@link Word}, as its text
     */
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
            return toJsArray(list);
        }
        if (value instanceof Map<?, ?> map) {
            return toJsObject(map);
        }
        return JSString.valueOf(value.toString());
    }

    /** @return {@code list} as a JS array */
    static JSArray<@Nullable JSObject> toJsArray(List<?> list) {
        JSArray<@Nullable JSObject> array = new JSArray<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            array.set(i, toJs(list.get(i)));
        }
        return array;
    }

    /** @return {@code map} as a JS object, each key its own property */
    static JSObject toJsObject(Map<?, ?> map) {
        JSMapLike<@Nullable JSObject> object = JSObjects.create();
        map.forEach((key, entry) -> {
            String name = String.valueOf(key);
            if (name.equals("__proto__")) {
                // assigned, it would set the object's prototype instead, as a column or attribute so named asks
                defineProperty(object, name, toJs(entry));
            } else {
                object.set(name, toJs(entry));
            }
        });
        return object;
    }

    @JSBody(params = {"object", "name", "value"}, script = "Object.defineProperty(object, name, "
            + "{value: value, writable: true, enumerable: true, configurable: true});")
    private static native void defineProperty(JSObject object, String name, @Nullable JSObject value);

    /** @return {@code map} as a JS object, or {@code null} */
    static @Nullable JSObject toJsObjectOrNull(@Nullable Map<?, ?> map) {
        return map != null ? toJsObject(map) : null;
    }
}
