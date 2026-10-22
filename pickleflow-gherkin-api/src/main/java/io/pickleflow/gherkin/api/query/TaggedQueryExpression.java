package io.pickleflow.gherkin.api.query;

import java.util.Objects;

/**
 * Matches targets carrying a tag of the given name at any level; renders as {@code @name}.
 *
 * @param name tag name without the leading {@code @}
 */
record TaggedQueryExpression(String name) implements QueryExpression {

    TaggedQueryExpression {
        Objects.requireNonNull(name, "tagName must not be null");
        name = name.trim();
        if (name.startsWith("@")) {
            name = name.substring(1).trim();
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("tagName must not be blank");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.')) {
                throw new IllegalArgumentException("Invalid tag name: '" + name + "'");
            }
        }
    }

    @Override
    public boolean matches(QueryTarget target) {
        return target.tags().stream().anyMatch(tag -> tag.matchesName(name));
    }

    @Override
    public String asString() {
        return "@" + name;
    }

    @Override
    public String toString() {
        return asString();
    }
}
