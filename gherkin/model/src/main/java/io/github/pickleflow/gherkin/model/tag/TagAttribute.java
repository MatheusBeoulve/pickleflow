package io.github.pickleflow.gherkin.model.tag;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * One attribute of a {@link TagType}, as data.
 *
 * @param name         the attribute's name, as tags write it ({@code maxAttempts = 3})
 * @param type         the values it takes
 * @param defaultValue its default as a plain value (see {@link TagValues}), or {@code null} when it has none and is
 *                     therefore required
 * @param aliases      the other attributes of its tag type that mirror it ({@code @AliasFor}); giving one gives this one
 * @since 0.1.0
 */
public record TagAttribute(String name, AttributeType type, @Nullable Object defaultValue, List<String> aliases) {

    /**
     * @throws NullPointerException if a component but {@code defaultValue} is {@code null}
     */
    public TagAttribute {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        aliases = List.copyOf(aliases);
    }

    /**
     * @param name         the attribute's name
     * @param type         the values it takes
     * @param defaultValue its default as a plain value, or {@code null} when it is required
     * @return the attribute, mirroring no other
     */
    public static TagAttribute of(String name, AttributeType type, @Nullable Object defaultValue) {
        return new TagAttribute(name, type, defaultValue, List.of());
    }

    /**
     * @return whether a tag must give it (it has no default)
     */
    public boolean required() {
        return defaultValue == null;
    }
}
