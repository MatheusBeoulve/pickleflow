package io.pickleflow.gherkin.model.tag;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The rules a tag's values follow, against its {@link TagType}: which attributes it may give, which it must, and what
 * each value means. Editors, validation and binding to annotation instances all use these rules, so they agree.
 *
 * <p>A tag's single or {@code value} entry ({@code @Priority(2)}) feeds the {@code value} attribute, or the only
 * attribute of a type that declares just one. Values become <em>plain values</em>: {@link String} for text and class
 * names, {@link Character} for exactly one character, {@link Boolean}, the boxed number of the attribute's kind (exact: a
 * value that does not fit fails), the declared name of an enum constant (matched ignoring case, optionally qualified by
 * the enum's name, as {@code Mode.READ} or {@code com.example.Mode.READ}), a
 * {@code Map<String, Object>} of plain values for a nested {@code { ... }} object, and a {@link List} for an array.</p>
 *
 * @since 0.1.0
 */
public final class TagValues {

    private TagValues() {}

    /**
     * What is wrong with one attribute of a tag.
     *
     * @param attribute the attribute
     * @param key       the tag's entry it is read from: its name, or {@code value} for a lone value
     * @param missing   whether a required attribute is not given
     * @param expected  the attribute's type as a schema writes it ({@code int}, {@code String[]}, {@code Mode})
     * @param allowed   the constants an enum attribute takes; empty otherwise
     * @param found     the value given, as written; empty when missing
     * @param reason    why it does not fit
     */
    public record AttributeProblem(String attribute, String key, boolean missing, String expected, List<String> allowed,
                                   String found, String reason) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public AttributeProblem {
            Objects.requireNonNull(attribute, "attribute");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(expected, "expected");
            allowed = List.copyOf(allowed);
            Objects.requireNonNull(found, "found");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * @param type a tag type
     * @param tag  a tag of that type
     * @return the entries of {@code tag} that {@code type} does not declare, in the tag's order; a lone value counts
     *         as the {@code value} attribute, or as the only attribute of a type that has one
     */
    public static List<String> unknownAttributes(TagType type, Tag tag) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tag, "tag");
        Set<String> declared = new HashSet<>();
        for (TagAttribute attribute : type.attributes()) {
            declared.add(attribute.name());
        }
        List<String> unknown = new ArrayList<>();
        for (String name : tag.attributes().keySet()) {
            boolean loneValue = "value".equals(name) && type.attributes().size() == 1;
            if (!declared.contains(name) && !loneValue) {
                unknown.add(name);
            }
        }
        return unknown;
    }

    /**
     * @param type a tag type
     * @param tag  a tag of that type, with no {@linkplain #unknownAttributes(TagType, Tag) unknown attribute}
     * @return each attribute that is required and not given, or given a value its type does not take, in the type's
     *         attribute order
     */
    public static List<AttributeProblem> problems(TagType type, Tag tag) {
        return problems(type, tag, null);
    }

    /**
     * Checks attribute presence and value types for {@code tag} against {@code type}. When {@code valueSyntax} is
     * non-null, closed runtime placeholders and expressions recognized by {@code valueSyntax} defer runtime value
     * checking (whole-span values defer any attribute type; interpolated string templates defer scalar/non-object
     * attributes).
     *
     * @param type        a tag type
     * @param tag         a tag of that type
     * @param valueSyntax placeholder/expression syntax to defer runtime values for, or {@code null} for strict static
     *                    validation (e.g. post-interpolation)
     * @return each attribute that is required and not given, or given a value its type does not take, in the type's
     *         attribute order
     */
    public static List<AttributeProblem> problems(TagType type, Tag tag, @Nullable ValueSyntax valueSyntax) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tag, "tag");
        List<AttributeProblem> problems = new ArrayList<>();
        for (TagAttribute attribute : type.attributes()) {
            String key = attribute.name();
            Object raw = tag.attributes().get(key);
            if (raw == null && type.attributes().size() == 1 && tag.attributes().containsKey("value")) {
                key = "value";
                raw = tag.attributes().get("value");
            }
            AttributeType attributeType = attribute.type();
            if (raw == null) {
                if (attribute.required() && attribute.aliases().stream().noneMatch(tag.attributes()::containsKey)) {
                    problems.add(new AttributeProblem(attribute.name(), key, true, attributeType.written(), List.of(),
                            "", "missing required attribute '" + attribute.name() + "'"));
                }
                continue;
            }
            try {
                checkValue(raw, attributeType, valueSyntax);
            } catch (RuntimeException e) {
                problems.add(new AttributeProblem(attribute.name(), key, false, attributeType.written(),
                        attributeType.constants(), written(raw),
                        Objects.requireNonNullElse(e.getMessage(), "not a " + attributeType.written())));
            }
        }
        return problems;
    }

    /**
     * Checks whether {@code tag} supplies conflicting values for two attributes declared as {@code @AliasFor} aliases of
     * each other. When {@code valueSyntax} is non-null and either side contains a dynamic span, checking defers to
     * runtime.
     *
     * @param type        a tag type
     * @param tag         a tag of that type
     * @param valueSyntax placeholder/expression syntax to defer runtime values for, or {@code null} for strict check
     * @return error message naming the conflicting attributes, or empty when consistent or deferred
     */
    public static Optional<String> aliasConflict(TagType type, Tag tag, @Nullable ValueSyntax valueSyntax) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tag, "tag");
        Map<String, TagAttribute> byName = new LinkedHashMap<>(type.attributes().size());
        for (TagAttribute attr : type.attributes()) {
            byName.put(attr.name(), attr);
        }
        for (TagAttribute first : type.attributes()) {
            Object rawFirst = tag.attributes().get(first.name());
            if (rawFirst == null) {
                continue;
            }
            for (String alias : first.aliases()) {
                if (first.name().compareTo(alias) >= 0) {
                    continue;
                }
                TagAttribute second = byName.get(alias);
                if (second == null) {
                    continue;
                }
                Object rawSecond = tag.attributes().get(second.name());
                if (rawSecond == null) {
                    continue;
                }
                if (valueSyntax != null && (hasDynamicValue(rawFirst, valueSyntax)
                        || hasDynamicValue(rawSecond, valueSyntax))) {
                    continue;
                }
                try {
                    Object plainFirst = plain(rawFirst, first.type());
                    Object plainSecond = plain(rawSecond, second.type());
                    if (!Objects.deepEquals(plainFirst, plainSecond)) {
                        return Optional.of("Attributes '" + first.name() + "' and '" + second.name() + "' of @"
                                + type.name() + " are aliases of each other but declare different values");
                    }
                } catch (RuntimeException ignored) {
                    // invalid attribute value itself is reported via AttributeProblem
                }
            }
        }
        return Optional.empty();
    }

    private static void checkValue(Object raw, AttributeType type, @Nullable ValueSyntax valueSyntax) {
        if (valueSyntax == null) {
            plain(raw, type);
            return;
        }
        if (raw instanceof String text && isWholeDynamicSpan(text, valueSyntax)) {
            return;
        }
        if (type.array()) {
            List<?> items = raw instanceof List<?> list ? list : List.of(raw);
            AttributeType element = new AttributeType(type.kind(), false, type.name(), type.constants(), type.nested());
            for (Object item : items) {
                checkValue(Objects.requireNonNull(item, "an array holds no null"), element, valueSyntax);
            }
            return;
        }
        if (raw instanceof String text && isInterpolatedTemplate(text, valueSyntax)) {
            if (type.kind() == AttributeType.Kind.TAG) {
                throw new IllegalArgumentException("expected a { ... } object for " + type.name());
            }
            return;
        }
        if (type.kind() == AttributeType.Kind.TAG) {
            TagType nested = Objects.requireNonNull(type.nested(), "a TAG type has its tag type");
            if (!(raw instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("expected a { ... } object for " + type.name());
            }
            Tag nestedTag = mapAsTag(nested, map);
            List<String> unknown = unknownAttributes(nested, nestedTag);
            if (!unknown.isEmpty()) {
                throw new MetaTagException("Meta tag @" + nested.name() + " has no attribute"
                        + (unknown.size() > 1 ? "s " : " ") + String.join(", ", unknown));
            }
            List<AttributeProblem> nestedProblems = problems(nested, nestedTag, valueSyntax);
            if (!nestedProblems.isEmpty()) {
                throw new MetaTagException(nestedProblems.get(0).reason());
            }
            Optional<String> conflict = aliasConflict(nested, nestedTag, valueSyntax);
            if (conflict.isPresent()) {
                throw new MetaTagException(conflict.get());
            }
            return;
        }
        plain(raw, type);
    }

    private static boolean isWholeDynamicSpan(String text, ValueSyntax valueSyntax) {
        List<ValueSpan> spans = valueSyntax.find(text);
        return spans.size() == 1 && spans.get(0).closed() && spans.get(0).start() == 0
                && spans.get(0).end() == text.length();
    }

    private static boolean isInterpolatedTemplate(String text, ValueSyntax valueSyntax) {
        List<ValueSpan> spans = valueSyntax.find(text);
        return !spans.isEmpty() && spans.stream().allMatch(ValueSpan::closed);
    }

    private static boolean hasDynamicValue(Object raw, ValueSyntax valueSyntax) {
        return switch (raw) {
            case String text -> isInterpolatedTemplate(text, valueSyntax);
            case List<?> list -> list.stream().anyMatch(item -> item != null && hasDynamicValue(item, valueSyntax));
            case Map<?, ?> map -> map.values().stream()
                    .anyMatch(item -> item != null && hasDynamicValue(item, valueSyntax));
            default -> false;
        };
    }

    /**
     * @param type a tag type
     * @param tag  a tag of that type
     * @return the plain value of each attribute the tag gives, in the type's attribute order; attributes it omits are
     *         left out (their defaults are the type's)
     * @throws MetaTagException if the tag gives an attribute the type does not declare, a required attribute is
     *                          missing, or a value does not fit its attribute
     */
    public static Map<String, Object> values(TagType type, Tag tag) {
        List<String> unknown = unknownAttributes(type, tag);
        if (!unknown.isEmpty()) {
            throw new MetaTagException("Meta tag @" + type.name() + " has no attribute"
                    + (unknown.size() > 1 ? "s " : " ") + String.join(", ", unknown));
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (TagAttribute attribute : type.attributes()) {
            Object raw = tag.attributes().get(attribute.name());
            if (raw == null && type.attributes().size() == 1 && tag.attributes().containsKey("value")) {
                raw = tag.attributes().get("value");
            }
            if (raw != null) {
                try {
                    values.put(attribute.name(), plain(raw, attribute.type()));
                } catch (RuntimeException e) {
                    throw new MetaTagException("Cannot bind attribute '" + attribute.name() + "' of tag @"
                            + type.name() + " to " + attribute.type().written() + ": " + e.getMessage(), e);
                }
            } else if (attribute.required()
                    && attribute.aliases().stream().noneMatch(tag.attributes()::containsKey)) {
                throw new MetaTagException("Meta tag @" + type.name()
                        + " is missing required attribute '" + attribute.name() + "'");
            }
        }
        Optional<String> conflict = aliasConflict(type, tag, null);
        if (conflict.isPresent()) {
            throw new MetaTagException(conflict.get());
        }
        return values;
    }

    /**
     * @param raw  a value as a tag holds it (text, number, boolean, {@link io.pickleflow.gherkin.model.Word}, nested
     *             {@code Map} object, list), or a plain value
     * @param type the attribute type it is for
     * @return its plain value
     * @throws IllegalArgumentException if it does not fit {@code type}
     * @throws MetaTagException         if it is a nested object that does not fit its tag type
     */
    public static Object plain(Object raw, AttributeType type) {
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(type, "type");
        if (type.array()) {
            List<?> items = raw instanceof List<?> list ? list : List.of(raw);
            AttributeType element = new AttributeType(type.kind(), false, type.name(), type.constants(), type.nested());
            List<Object> values = new ArrayList<>(items.size());
            for (Object item : items) {
                values.add(plain(Objects.requireNonNull(item, "an array holds no null"), element));
            }
            return List.copyOf(values);
        }
        if (raw instanceof List<?>) {
            throw new IllegalArgumentException("expected a single " + type.written() + ", got an array");
        }
        if (raw instanceof Map<?, ?> && type.kind() != AttributeType.Kind.TAG) {
            throw new IllegalArgumentException("expected " + type.written() + ", got an object");
        }
        return switch (type.kind()) {
            case TAG -> nested(raw, type);
            case STRING -> raw.toString();
            case CHAR -> character(raw);
            case ENUM -> constant(text(raw), type);
            case BOOLEAN -> bool(raw);
            case CLASS -> text(raw);
            case BYTE, SHORT, INT, LONG, FLOAT, DOUBLE -> number(raw, type.kind());
        };
    }

    private static Object nested(Object raw, AttributeType type) {
        TagType nested = Objects.requireNonNull(type.nested(), "a TAG type has its tag type");
        if (raw instanceof Map<?, ?> map) {
            return values(nested, mapAsTag(nested, map));
        }
        throw new IllegalArgumentException("expected a { ... } object for " + type.name());
    }

    private static Tag mapAsTag(TagType nested, Map<?, ?> map) {
        Map<String, Object> attrs = new LinkedHashMap<>(map.size());
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("expected String attribute name in @" + nested.name() + " object");
            }
            Object val = entry.getValue();
            if (val == null) {
                throw new IllegalArgumentException("attribute '" + key + "' of @" + nested.name() + " cannot be null");
            }
            attrs.put(key, val);
        }
        return new Tag(nested.name(), attrs);
    }

    private static String text(Object raw) {
        return raw.toString().trim();
    }

    private static Character character(Object raw) {
        if (raw instanceof Character character) {
            return character;
        }
        String text = raw.toString();
        if (text.length() == 1) {
            return text.charAt(0);
        }
        throw new IllegalArgumentException("expected single character, got '" + text + "'");
    }

    private static String constant(String text, AttributeType type) {
        int dot = text.lastIndexOf('.');
        String constant = text.substring(dot + 1);
        if (dot >= 0) {
            String qualifier = text.substring(0, dot);
            if (!qualifier.equals(type.name()) && !qualifier.endsWith("." + type.name())) {
                throw new IllegalArgumentException(
                        "No enum constant " + type.name() + "." + constant + " in " + qualifier);
            }
        }
        for (String declared : type.constants()) {
            if (declared.equalsIgnoreCase(constant)) {
                return declared;
            }
        }
        throw new IllegalArgumentException("No enum constant " + type.name() + "." + constant);
    }

    private static Boolean bool(Object raw) {
        if (raw instanceof Boolean value) {
            return value;
        }
        String text = text(raw);
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text)) {
            return false;
        }
        throw new IllegalArgumentException("invalid boolean '" + text + "'");
    }

    /** A number or numeric text, exactly as {@code kind}: whole and in range for an integral kind, finite otherwise. */
    private static Object number(Object raw, AttributeType.Kind kind) {
        String text = text(raw);
        BigDecimal value;
        try {
            value = raw instanceof BigDecimal exact ? exact
                    : new BigDecimal(raw instanceof Number number ? number.toString() : text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + text + "' is not a number", e);
        }
        String name = kind.name().toLowerCase(Locale.ROOT);
        try {
            switch (kind) {
                case INT -> {
                    return value.intValueExact();
                }
                case LONG -> {
                    return value.longValueExact();
                }
                case SHORT -> {
                    return value.shortValueExact();
                }
                case BYTE -> {
                    return value.byteValueExact();
                }
                default -> {
                    // floating point, below
                }
            }
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("'" + text + "' is not a whole number in the range of " + name, e);
        }
        if (kind == AttributeType.Kind.FLOAT) {
            float converted = value.floatValue();
            if (Float.isInfinite(converted)) {
                throw new IllegalArgumentException("'" + text + "' is out of the range of float");
            }
            return converted;
        }
        double converted = value.doubleValue();
        if (Double.isInfinite(converted)) {
            throw new IllegalArgumentException("'" + text + "' is out of the range of double");
        }
        return converted;
    }

    /** A value as a tag writes it, for messages. */
    static String written(@Nullable Object raw) {
        return switch (raw) {
            case null -> "";
            case List<?> items -> items.stream().map(TagValues::written).toList().toString();
            case Map<?, ?> map -> writtenMap(map);
            default -> raw.toString();
        };
    }

    private static String writtenMap(Map<?, ?> map) {
        if (map.isEmpty()) {
            return "{}";
        }
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) {
                out.append(", ");
            }
            first = false;
            out.append(entry.getKey()).append(" = ").append(written(entry.getValue()));
        }
        return out.append('}').toString();
    }
}
