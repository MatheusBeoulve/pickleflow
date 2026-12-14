package io.pickleflow.gherkin.model.query;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Shared path lookup and scalar/object matching for {@link TagQueryExpression} and {@link TagObjectFilter}.
 */
final class TagValueMatcher {

    private TagValueMatcher() {}

    static String @Nullable [] splitPath(String path) {
        if (path.isEmpty() || path.charAt(0) == '.' || path.charAt(path.length() - 1) == '.') {
            return null;
        }
        int count = 1;
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) == '.') {
                if (path.charAt(i + 1) == '.') {
                    return null;
                }
                count++;
            }
        }
        String[] segments = new String[count];
        int segmentIndex = 0;
        int start = 0;
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) == '.') {
                segments[segmentIndex++] = path.substring(start, i);
                start = i + 1;
            }
        }
        segments[segmentIndex] = path.substring(start);
        return segments;
    }

    static List<Object> resolvePath(Map<?, ?> root, String path) {
        if (root.containsKey(path)) {
            Object direct = root.get(path);
            return direct == null ? List.of() : List.of(direct);
        }
        if (path.indexOf('.') < 0) {
            return List.of();
        }
        String[] segments = splitPath(path);
        if (segments == null) {
            return List.of();
        }
        List<Object> results = new ArrayList<>();
        collectValues(root, segments, 0, results);
        return results;
    }

    private static void collectValues(Object current, String[] segments, int offset, List<Object> out) {
        if (offset == segments.length) {
            out.add(current);
            return;
        }
        if (current instanceof Map<?, ?> map) {
            Object next = map.get(segments[offset]);
            if (next != null) {
                collectValues(next, segments, offset + 1, out);
            }
        } else if (current instanceof Collection<?> items) {
            for (Object item : items) {
                @SuppressWarnings("ConstantValue") // defensive: user-supplied collections may hold null
                boolean present = item != null;
                if (present) {
                    collectValues(item, segments, offset, out);
                }
            }
        }
    }

    static @Nullable Object defaultValue(Map<?, ?> map) {
        if (map.containsKey("value")) {
            return map.get("value");
        }
        if (map.size() == 1) {
            return map.values().iterator().next();
        }
        return null;
    }

    static boolean matchesScalar(List<Object> candidates, TagOperator operator, String expected,
                                 @Nullable Pattern regex) {
        if (candidates.isEmpty()) {
            return false;
        }
        boolean sawScalar = false;
        boolean sawEmptyCollection = false;
        for (Object candidate : candidates) {
            if (candidate instanceof Collection<?> items) {
                if (items.isEmpty()) {
                    sawEmptyCollection = true;
                    continue;
                }
                for (Object item : items) {
                    @SuppressWarnings("ConstantValue") // defensive: user-supplied collections may hold null
                    boolean skip = item == null || item instanceof Map<?, ?> || item instanceof Collection<?>;
                    if (skip) {
                        continue;
                    }
                    sawScalar = true;
                    boolean matched = compares(text(item), operator, expected, regex);
                    if (operator == TagOperator.NOT_EQUALS) {
                        if (!matched) {
                            return false;
                        }
                    } else if (matched) {
                        return true;
                    }
                }
            } else if (!(candidate instanceof Map<?, ?>)) {
                sawScalar = true;
                boolean matched = compares(text(candidate), operator, expected, regex);
                if (operator == TagOperator.NOT_EQUALS) {
                    if (!matched) {
                        return false;
                    }
                } else if (matched) {
                    return true;
                }
            }
        }
        return operator == TagOperator.NOT_EQUALS && (sawScalar || sawEmptyCollection);
    }

    static boolean matchesObject(List<Object> candidates, TagObjectFilter filter) {
        for (Object candidate : candidates) {
            if (candidate instanceof Map<?, ?> map) {
                if (filter.matchesObject(map)) {
                    return true;
                }
            } else if (candidate instanceof Collection<?> items) {
                for (Object item : items) {
                    if (item instanceof Map<?, ?> map && filter.matchesObject(map)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static String formatBraces(TagObjectFilter filter) {
        return filter.isAny() ? "{}" : "{ " + filter.asString() + " }";
    }

    private static boolean compares(String actual, TagOperator operator, String expected, @Nullable Pattern regex) {
        return switch (operator) {
            case EQUALS -> isEqual(actual, expected);
            case NOT_EQUALS -> !isEqual(actual, expected);
            case MATCHES -> regex != null && regex.matcher(actual).find();
            case GREATER, GREATER_OR_EQUAL, LESS, LESS_OR_EQUAL -> {
                BigDecimal left = number(actual);
                BigDecimal right = number(expected);
                if (left == null || right == null) {
                    yield false;
                }
                int order = left.compareTo(right);
                yield switch (operator) {
                    case GREATER -> order > 0;
                    case GREATER_OR_EQUAL -> order >= 0;
                    case LESS -> order < 0;
                    default -> order <= 0;
                };
            }
        };
    }

    private static boolean isEqual(String actual, String expected) {
        BigDecimal left = number(actual);
        BigDecimal right = number(expected);
        return (left != null && right != null) ? left.compareTo(right) == 0 : actual.equalsIgnoreCase(expected.trim());
    }

    private static String text(Object value) {
        return String.valueOf(value).trim();
    }

    private static @Nullable BigDecimal number(String text) {
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
