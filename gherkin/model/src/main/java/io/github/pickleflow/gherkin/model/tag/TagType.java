package io.github.pickleflow.gherkin.model.tag;

import io.github.pickleflow.gherkin.model.SourceLocation;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * A tag type, as data: what a {@code @Meta} annotation declares about the tags it describes. Tag types are always
 * read from annotations (by reflection, from class files, from an IDE's index, or from vocabulary data generated from
 * them), never written by hand; checking tags needs only this view, so it runs where no class can be loaded.
 *
 * @param id               canonical identifier within a vocabulary (such as the annotation's fully qualified name)
 * @param name             the tag's name as feature files write it, without {@code @}
 * @param aliases          further names the tag may be written with, such as translations
 * @param description      what the tag means, for hovers; may be empty
 * @param targets          the elements the tag may annotate, in declaration order
 * @param repeatable       whether an element may carry the tag more than once
 * @param deprecatedReason why the tag is deprecated; empty when it is not
 * @param attributes       the attributes, sorted by name (Java reflection knows no declaration order)
 * @param required         the elements that must carry the tag, on themselves or on an enclosing element, in
 *                         declaration order; empty when the tag is optional everywhere
 * @param source           where the tag type is declared, for tools to show and follow; {@code null} when not known.
 *                         Checking tags never reads it
 * @since 0.1.0
 */
public record TagType(String id, String name, List<String> aliases, String description, List<MetaTarget> targets,
                      boolean repeatable, String deprecatedReason, List<TagAttribute> attributes,
                      List<MetaTarget> required, @Nullable SourceLocation source) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code id} or {@code name} is blank, two attributes share a name, or the tag
     *                                  is required on an element that no target is or encloses
     */
    public TagType {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("a tag type needs an id");
        }
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a tag type needs a name");
        }
        aliases = List.copyOf(aliases);
        Objects.requireNonNull(description, "description");
        targets = List.copyOf(targets);
        Objects.requireNonNull(deprecatedReason, "deprecatedReason");
        attributes = List.copyOf(attributes);
        if (attributes.stream().map(TagAttribute::name).distinct().count() != attributes.size()) {
            throw new IllegalArgumentException("@" + name + " declares an attribute twice");
        }
        required = List.copyOf(required);
        for (MetaTarget element : required) {
            if (targets.stream().noneMatch(target -> encloses(target, element))) {
                throw new IllegalArgumentException("@" + name + " is required on every "
                        + element.name().toLowerCase(Locale.ROOT) + " but may annotate none of them, nor what encloses"
                        + " them");
            }
        }
    }

    /**
     * A tag type with no known {@link #source()}.
     *
     * @param id               canonical identifier within a vocabulary
     * @param name             the tag's name as feature files write it, without {@code @}
     * @param aliases          further names the tag may be written with
     * @param description      what the tag means; may be empty
     * @param targets          the elements the tag may annotate
     * @param repeatable       whether an element may carry the tag more than once
     * @param deprecatedReason why the tag is deprecated; empty when it is not
     * @param attributes       the attributes, sorted by name
     * @param required         the elements that must carry the tag
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException as the canonical constructor
     */
    public TagType(String id, String name, List<String> aliases, String description, List<MetaTarget> targets,
                   boolean repeatable, String deprecatedReason, List<TagAttribute> attributes,
                   List<MetaTarget> required) {
        this(id, name, aliases, description, targets, repeatable, deprecatedReason, attributes, required, null);
    }

    /**
     * @param source where the tag type is declared, or {@code null} when not known
     * @return this tag type, declared there
     */
    public TagType withSource(@Nullable SourceLocation source) {
        return new TagType(id, name, aliases, description, targets, repeatable, deprecatedReason, attributes, required,
                source);
    }

    /**
     * A tag type optional everywhere.
     *
     * @param id               canonical identifier within a vocabulary
     * @param name             the tag's name as feature files write it, without {@code @}
     * @param aliases          further names the tag may be written with
     * @param description      what the tag means; may be empty
     * @param targets          the elements the tag may annotate
     * @param repeatable       whether an element may carry the tag more than once
     * @param deprecatedReason why the tag is deprecated; empty when it is not
     * @param attributes       the attributes, sorted by name
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code id} or {@code name} is blank, or two attributes share a name
     */
    public TagType(String id, String name, List<String> aliases, String description, List<MetaTarget> targets,
                   boolean repeatable, String deprecatedReason, List<TagAttribute> attributes) {
        this(id, name, aliases, description, targets, repeatable, deprecatedReason, attributes, List.of());
    }

    /**
     * Whether a tag on {@code outer} reaches {@code inner}: the same element, or one enclosing it (a feature encloses
     * its rules, scenarios and Examples; a rule its scenarios and their Examples; a scenario its Examples).
     */
    private static boolean encloses(MetaTarget outer, MetaTarget inner) {
        return switch (outer) {
            case FEATURE -> true;
            case RULE -> inner != MetaTarget.FEATURE;
            case SCENARIO -> inner == MetaTarget.SCENARIO || inner == MetaTarget.EXAMPLES;
            case EXAMPLES -> inner == MetaTarget.EXAMPLES;
        };
    }

    /**
     * @return the names the tag may be written with: {@link #name()}, then its {@link #aliases()}
     */
    public List<String> names() {
        List<String> names = new ArrayList<>(aliases.size() + 1);
        names.add(name);
        names.addAll(aliases);
        return List.copyOf(names);
    }

    /**
     * @param attribute an attribute name
     * @return the attribute of that name, or empty
     */
    public Optional<TagAttribute> attribute(String attribute) {
        Objects.requireNonNull(attribute, "attribute");
        return attributes.stream().filter(candidate -> candidate.name().equals(attribute)).findFirst();
    }

    /**
     * @param element a kind of element
     * @return whether every element of that kind must carry the tag
     */
    public boolean requiredOn(MetaTarget element) {
        return required.contains(Objects.requireNonNull(element, "element"));
    }

    /**
     * @return whether the tag is deprecated
     */
    public boolean deprecated() {
        return !deprecatedReason.isEmpty();
    }
}
