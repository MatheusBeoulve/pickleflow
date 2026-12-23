package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable representation of a tag or Java-annotation-style tag in an Extended Gherkin feature file.
 *
 * <p>A tag is a value of the model, independent of how it is written: the Extended Gherkin text syntax reads and
 * prints it in the implementation ({@code TagSyntax}), which also binds its attributes to a typed {@code @Meta}
 * annotation ({@code MetaAnnotations}).</p>
 *
 * @param name       normalized tag name including the leading {@code @}; it cannot contain whitespace, so a constructor
 *                   given such a name throws {@link IllegalArgumentException}
 * @param attributes unmodifiable map of tag attribute key-value pairs: strings, unquoted {@link Word}s, numbers,
 *                   booleans, nested object maps ({@code Map<String, Object>}), and lists of these; list and map
 *                   values (arrays, nested {@code { ... }} objects) are copied into unmodifiable collections, at every
 *                   depth
 * @param line       the 1-based line of its {@code @}, or {@code 0} if unknown; like {@code column}, it is not part of
 *                   {@link #equals(Object) equality}, so a tag read from a file equals the same tag built in code
 * @param column     the 1-based column of its {@code @}, or {@code 0} if unknown
 * @since 0.1.0
 */
public record Tag(String name, Map<String, Object> attributes, int line, int column) implements Located {

    /**
     * Reads the name with an {@code @} (added when missing; {@code null} or blank is {@code @}) and copies the
     * attributes; a negative line or column becomes {@code 0}, unknown.
     *
     * @throws IllegalArgumentException if the name holds whitespace
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public Tag {
        name = normalizeName(name);
        if (name.codePoints().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("A tag name cannot contain whitespace: '" + name + "'");
        }
        attributes = (attributes == null || attributes.isEmpty())
                ? Map.of()
                : unmodifiableCopy(attributes);
        line = Math.max(line, 0);
        column = Math.max(column, 0);
    }

    /**
     * A tag built in code, whose position is unknown.
     *
     * @param name       tag name, with or without {@code @}
     * @param attributes its attributes
     */
    public Tag(String name, Map<String, Object> attributes) {
        this(name, attributes, 0, 0);
    }

    private static Map<String, Object> unmodifiableCopy(Map<String, Object> attributes) {
        Map<String, Object> copy = new LinkedHashMap<>();
        attributes.forEach((key, value) -> copy.put(key, unmodifiableValue(value)));
        return Collections.unmodifiableMap(copy);
    }

    private static Object unmodifiableValue(Object value) {
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(unmodifiableValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        if (value instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                return Map.of();
            }
            Map<Object, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(key, unmodifiableValue(item)));
            return Collections.unmodifiableMap(copy);
        }
        return value;
    }

    /**
     * Constructs a marker tag with the given name and no attributes.
     *
     * @param name tag name (with or without {@code @})
     */
    public Tag(String name) {
        this(name, Map.of());
    }

    /**
     * Constructs a single-value tag with the given name and default {@code "value"} attribute.
     *
     * @param name  tag name (with or without {@code @})
     * @param value single attribute value, or {@code null} for a bare marker tag
     */
    public Tag(String name, @Nullable Object value) {
        this(name, value != null ? Map.of("value", value) : Map.of());
    }

    /**
     * Creates a marker {@link Tag} with the given name.
     *
     * @param name tag name (with or without {@code @})
     * @return new {@link Tag}
     */
    public static Tag of(String name) {
        return new Tag(name);
    }

    /**
     * Creates a single-value {@link Tag} (e.g. {@code @Issue("JIRA-123")}).
     *
     * @param name  tag name (with or without {@code @})
     * @param value default {@code "value"} attribute
     * @return new {@link Tag}
     */
    public static Tag of(String name, @Nullable Object value) {
        return new Tag(name, value);
    }

    /**
     * Creates a multi-attribute {@link Tag}.
     *
     * @param name       tag name (with or without {@code @})
     * @param attributes attribute map
     * @return new {@link Tag}
     */
    public static Tag of(String name, Map<String, Object> attributes) {
        return new Tag(name, attributes);
    }

    /**
     * Returns the tag name without the leading {@code @} prefix.
     *
     * @return bare tag name
     */
    public String nameWithoutPrefix() {
        return name.startsWith("@") ? name.substring(1) : name;
    }

    /**
     * Returns {@code true} if this tag carries attributes or arguments.
     *
     * @return {@code true} when attributes are present
     */
    public boolean isAnnotation() {
        return !attributes.isEmpty();
    }

    /**
     * Returns the default single value (keyed by {@code "value"}), or the sole attribute
     * value if exactly one attribute is present.
     *
     * @return optional single value
     */
    public Optional<Object> value() {
        if (attributes.containsKey("value")) {
            return Optional.ofNullable(attributes.get("value"));
        }
        if (attributes.size() == 1) {
            return Optional.of(attributes.values().iterator().next());
        }
        return Optional.empty();
    }

    /**
     * Returns an attribute value by key.
     *
     * @param key attribute name
     * @return optional attribute value
     */
    public Optional<Object> attribute(@Nullable String key) {
        return key == null ? Optional.empty() : Optional.ofNullable(attributes.get(key));
    }

    /**
     * Checks whether an attribute key exists on this tag.
     *
     * @param key attribute name
     * @return {@code true} if present
     */
    public boolean hasAttribute(@Nullable String key) {
        return key != null && attributes.containsKey(key);
    }

    /**
     * Checks if this tag matches the given tag name (case-insensitive, with or without {@code @}).
     *
     * @param tagName tag name to match
     * @return {@code true} if names match
     */
    public boolean matchesName(@Nullable String tagName) {
        if (tagName == null) {
            return false;
        }
        return name.equalsIgnoreCase(normalizeName(tagName));
    }

    private static String normalizeName(@Nullable String name) {
        if (name == null) {
            return "@";
        }
        String cleaned = name.startsWith("\uFEFF") ? name.substring(1) : name;
        cleaned = cleaned.trim();
        if (cleaned.isEmpty()) {
            return "@";
        }
        return cleaned.startsWith("@") ? cleaned : "@" + cleaned;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Tag that)) {
            return false;
        }
        return name.toLowerCase(Locale.ROOT).equals(that.name.toLowerCase(Locale.ROOT))
                && Objects.equals(attributes, that.attributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name.toLowerCase(Locale.ROOT), attributes);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Tag} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} initialized with the given tag name.
     *
     * @param name tag name (with or without {@code @})
     * @return a new builder
     */
    public static Builder builder(String name) {
        return new Builder().name(name);
    }

    /**
     * Returns a new {@link Builder} pre-populated with this tag's name and attributes.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder().name(name).attributes(attributes).line(line).column(column);
    }

    /**
     * Fluent builder for {@link Tag}.
     */
    public static final class Builder {

        private String name = "";
        private final Map<String, Object> attributes = new LinkedHashMap<>();
        private int line;
        private int column;

        private Builder() {}

        /**
         * @param line the 1-based line of the tag's {@code @}, or {@code 0} if unknown
         * @return this builder
         */
        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /**
         * @param column the 1-based column of the tag's {@code @}, or {@code 0} if unknown
         * @return this builder
         */
        public Builder column(int column) {
            this.column = column;
            return this;
        }

        /**
         * @param name the tag's name, with or without {@code @}
         * @return this builder
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * @param value its {@code value} attribute; {@code null} sets nothing
         * @return this builder
         */
        public Builder value(@Nullable Object value) {
            if (value != null) {
                this.attributes.put("value", value);
            }
            return this;
        }

        /**
         * @param key   the attribute's name; {@code null} sets nothing
         * @param value its value; {@code null} sets nothing
         * @return this builder
         */
        public Builder attribute(@Nullable String key, @Nullable Object value) {
            if (key != null && value != null) {
                this.attributes.put(key, value);
            }
            return this;
        }

        /**
         * @param attrs attributes to set, keeping the others; {@code null} keys and values are left out
         * @return this builder
         */
        public Builder attributes(@Nullable Map<? extends @Nullable String, ? extends @Nullable Object> attrs) {
            if (attrs != null) {
                for (Map.Entry<? extends @Nullable String, ? extends @Nullable Object> entry : attrs.entrySet()) {
                    String k = entry.getKey();
                    Object v = entry.getValue();
                    if (k != null && v != null) {
                        this.attributes.put(k, v);
                    }
                }
            }
            return this;
        }

        /**
         * @return the tag
         * @throws IllegalArgumentException if the name holds whitespace
         */
        public Tag build() {
            return new Tag(name, attributes, line, column);
        }
    }
}
