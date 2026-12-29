package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.glue.model.api.Unresolved;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reads annotation values as a {@link io.github.pickleflow.glue.model.api.GlueBackend} gives them. */
final class AnnotationValues {

    private AnnotationValues() {}

    /** Whether any of {@code values} is, or holds, a value the backend cannot evaluate. */
    static boolean unresolved(Map<String, Object> values) {
        for (Object value : values.values()) {
            if (containsUnresolved(value)) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code value} is, or holds, a value the backend cannot evaluate. */
    static boolean containsUnresolved(@Nullable Object value) {
        if (value instanceof Unresolved) {
            return true;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (containsUnresolved(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The strings of a value that is a string or a list of them; anything else is left out. */
    static List<String> strings(@Nullable Object value) {
        List<String> strings = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text) {
                    strings.add(text);
                }
            }
        } else if (value instanceof String text) {
            strings.add(text);
        }
        return strings;
    }

    /** The constant of {@code type} named {@code value}, else {@code fallback}. */
    static <E extends Enum<E>> E enumValue(Class<E> type, @Nullable Object value, E fallback) {
        if (value instanceof String name) {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(name)) {
                    return constant;
                }
            }
        }
        return fallback;
    }

    /** A value as text, empty when there is none. */
    static String text(@Nullable Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** The simple name of a class, from its binary name. */
    static String simpleName(String binaryName) {
        return binaryName.substring(Math.max(binaryName.lastIndexOf('.'), binaryName.lastIndexOf('$')) + 1);
    }
}
