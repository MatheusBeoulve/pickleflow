package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The one place a node's effective bindings match their {@link GlueFilter}s.
 */
final class BindingResolver {

    private final Map<String, QueryExpression> queries = new HashMap<>();
    private final Set<String> brokenQueries = new HashSet<>();
    private final Consumer<String> errors;

    BindingResolver(Consumer<String> errors) {
        this.errors = Objects.requireNonNull(errors, "errors");
    }

    /** Whether {@code filter} matches {@code target}. */
    boolean matches(GlueFilter filter, QueryTarget target) {
        for (String query : filter.queries()) {
            QueryExpression expression = queries.get(query);
            if (expression == null) {
                try {
                    expression = Queries.parse(query);
                } catch (QuerySyntaxException e) {
                    String message = "@Where(\"" + query + "\") cannot be read: " + e.getMessage();
                    if (brokenQueries.add(message)) {
                        errors.accept(message);
                    }
                    return false;
                }
                queries.put(query, expression);
            }
            if (!expression.matches(target)) {
                return false;
            }
        }
        for (GlueFilter.TagCondition condition : filter.conditions()) {
            if (!satisfies(target, condition)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether {@code target} carries the condition's tag with its values. A repeatable tag may be on any level; a tag
     * that is not is decided by the nearest level carrying it, which hides those further out, as a query decides.
     */
    private static boolean satisfies(QueryTarget target, GlueFilter.TagCondition condition) {
        if (condition.type().repeatable()) {
            return target.tags().stream().anyMatch(tag -> carries(tag, condition));
        }
        for (List<Tag> level : EffectiveTags.levels(target.feature(), target.rule().orElse(null),
                target.scenario().orElse(null))) {
            List<Tag> named = level.stream().filter(tag -> named(tag, condition.type())).toList();
            if (!named.isEmpty()) {
                return named.stream().anyMatch(tag -> carries(tag, condition));
            }
        }
        return false;
    }

    private static boolean named(Tag tag, TagType type) {
        String name = tag.nameWithoutPrefix().toLowerCase(Locale.ROOT);
        return type.names().stream().anyMatch(known -> known.toLowerCase(Locale.ROOT).equals(name));
    }

    /** Whether {@code tag} is of the condition's type, with its attribute values. */
    private static boolean carries(Tag tag, GlueFilter.TagCondition condition) {
        TagType type = condition.type();
        if (!named(tag, type)) {
            return false;
        }
        for (Map.Entry<String, Object> expected : condition.attributes().entrySet()) {
            TagAttribute attribute = type.attribute(expected.getKey()).orElse(null);
            Object actual = attribute == null ? null : actualAttribute(tag, type, attribute);
            if (actual == null || !Objects.deepEquals(expected.getValue(), actual)) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable Object actualAttribute(Tag tag, TagType type, TagAttribute attribute) {
        Object raw = tag.attributes().get(attribute.name());
        if (raw == null && type.attributes().size() == 1) {
            raw = tag.attributes().get("value");
        }
        if (raw == null) {
            for (String alias : attribute.aliases()) {
                raw = tag.attributes().get(alias);
                if (raw != null) {
                    break;
                }
            }
        }
        if (raw == null) {
            return attribute.defaultValue();
        }
        try {
            return TagValues.plain(raw, attribute.type());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
