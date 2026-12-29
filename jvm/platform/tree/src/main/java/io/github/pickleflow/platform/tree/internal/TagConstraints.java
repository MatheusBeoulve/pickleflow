package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.tag.MetaTagException;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.tree.BuildProblem;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The constraints of a file's nodes: the shared resources their tags lock and the pools they take a permit of, each
 * tag's values read once for the file.
 */
final class TagConstraints {

    private final Definitions definitions;
    private final String path;
    private final List<BuildProblem> errors;
    /** Each tag's values, by the tag as written, read once for the file's constraints. */
    private final Map<Tag, Map<String, Object>> tagValues = new HashMap<>();

    TagConstraints(Definitions definitions, FileBuild file) {
        this.definitions = definitions;
        this.path = file.path;
        this.errors = file.errors;
    }

    private Lock lock(Tag tag, TagType type, TagDefinition.Resource resource) {
        String name = resource.name();
        if (name.isEmpty()) {
            name = text(constant(tag, type, "value"));
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("@" + type.name() + " names no shared resource: give "
                    + "@SharedResource a value, or the tag a value");
        }
        String access = resource.accessAttribute().isEmpty() ? resource.access().name()
                : text(constant(tag, type, resource.accessAttribute())).toUpperCase(Locale.ROOT);
        try {
            return new Lock(name, Lock.Access.valueOf(access));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("@" + type.name() + " gives the access '" + access
                    + "', not READ or WRITE", e);
        }
    }

    private Permit permit(Tag tag, TagType type, TagDefinition.Pool pool) {
        String name = pool.name();
        if (name.isEmpty() && type.attribute("value").isPresent()) {
            name = text(constant(tag, type, "value"));
        }
        if (name.isBlank()) {
            name = type.name();
        }
        return new Permit(name, pool.size());
    }

    /** The value {@code tag} gives {@code attribute}, else its default. */
    private @Nullable Object constant(Tag tag, TagType type, String attribute) {
        Object value = values(tag, type).get(attribute);
        if (value == null) {
            value = type.attribute(attribute).map(TagAttribute::defaultValue).orElse(null);
        }
        return value;
    }

    /** The values {@code tag} gives, read once: a tag's values are as written, so every use sees the same. */
    private Map<String, Object> values(Tag tag, TagType type) {
        Map<String, Object> read = tagValues.get(tag);
        if (read == null) {
            try {
                read = TagValues.values(type, tag);
            } catch (MetaTagException e) {
                throw new IllegalArgumentException(e.getMessage(), e);
            }
            tagValues.put(tag, read);
        }
        return read;
    }

    private static String text(@Nullable Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** The constraints a node's own tags give it, in their order. */
    List<Constraint> constraints(List<Tag> ownTags, int line) {
        List<Constraint> constraints = new ArrayList<>();
        for (Tag tag : ownTags) {
            TagDefinition definition = definitions.definition(tag);
            if (definition == null) {
                continue;
            }
            try {
                TagDefinition.Resource resource = definition.resource();
                if (resource != null) {
                    constraints.add(lock(tag, definition.type(), resource));
                }
                TagDefinition.Pool pool = definition.pool();
                if (pool != null) {
                    Permit permit = permit(tag, definition.type(), pool);
                    definitions.agree(permit, definition.type());
                    constraints.add(permit);
                }
            } catch (IllegalArgumentException e) {
                errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.TAG_CONSTRAINT_INVALID, path,
                        line, String.valueOf(e.getMessage())));
            }
        }
        return constraints;
    }
}
