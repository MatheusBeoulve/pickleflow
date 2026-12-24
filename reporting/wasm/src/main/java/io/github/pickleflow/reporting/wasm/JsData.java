package io.github.pickleflow.reporting.wasm;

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
 * Reads a JavaScript value, as {@code JSON.parse} gives it, as plain data: the only class besides the exported ones
 * that touches JavaScript. Reading is bounded in depth and size, so a deeply nested or circular value never overflows
 * the stack or memory.
 */
final class JsData {

    /** How deep an event may nest: a plan's 64 levels of nodes, each an object in an array, and some. */
    private static final int MAX_DEPTH = 160;

    /** How many values an event may hold in all. */
    private static final int MAX_VALUES = 1_000_000;

    private JsData() {
    }

    /**
     * @param value an event, as {@code JSON.parse} gives it
     * @return its plain value: maps, lists, texts, booleans and numbers; a function, symbol or big integer as a text
     * @throws IllegalArgumentException if it nests deeper or holds more than an event may, as a cycle does
     */
    static @Nullable Object read(@Nullable JSObject value) {
        return read(value, 1, new int[] {0});
    }

    private static @Nullable Object read(@Nullable JSObject value, int depth, int[] seen) {
        if (value == null || JSObjects.isUndefined(value)) {
            return null;
        }
        if (depth > MAX_DEPTH || ++seen[0] > MAX_VALUES) {
            throw new IllegalArgumentException("the event nests too deeply or holds too many values");
        }
        return switch (JSObjects.typeOf(value)) {
            case "string" -> ((JSString) value).stringValue();
            case "boolean" -> ((JSBoolean) value).booleanValue();
            case "number" -> number(((JSNumber) value).doubleValue());
            case "object" -> {
                if (JSArray.isArray(value)) {
                    @SuppressWarnings("unchecked") // a JS array holds any value
                    JSArray<@Nullable JSObject> array = (JSArray<@Nullable JSObject>) value;
                    List<@Nullable Object> list = new ArrayList<>(array.getLength());
                    for (int i = 0; i < array.getLength(); i++) {
                        list.add(read(array.get(i), depth + 1, seen));
                    }
                    yield list;
                }
                String[] keys = JSObjects.keys(value);
                @SuppressWarnings("unchecked") // a JS object holds any value
                JSMapLike<@Nullable JSObject> object = (JSMapLike<@Nullable JSObject>) value;
                Map<String, @Nullable Object> map = new LinkedHashMap<>();
                for (String key : keys) {
                    map.put(key, read(object.get(key), depth + 1, seen));
                }
                yield map;
            }
            default -> JSObjects.typeOf(value);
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
}
