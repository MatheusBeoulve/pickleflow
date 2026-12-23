package io.github.pickleflow.gherkin.model.testing;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A tag type written as data, with what a producer leaves out at its usual value: allowed on every element, optional
 * everywhere, not repeatable, not deprecated, no description, no aliases, its id its name.
 */
public final class TagTypeBuilder {

    private final String name;
    private String id;
    private List<String> aliases = List.of();
    private String description = "";
    private List<MetaTarget> targets = List.of(MetaTarget.values());
    private boolean repeatable;
    private String deprecatedReason = "";
    private final List<TagAttribute> attributes = new ArrayList<>();
    private List<MetaTarget> required = List.of();

    private TagTypeBuilder(String name) {
        this.name = name;
        this.id = name;
    }

    /**
     * @param name the tag's name as feature files write it, without {@code @}
     * @return a builder of that tag type
     */
    public static TagTypeBuilder tagType(String name) {
        return new TagTypeBuilder(name);
    }

    /**
     * @param id its identifier within a vocabulary
     * @return this builder
     */
    public TagTypeBuilder id(String id) {
        this.id = id;
        return this;
    }

    /**
     * @param aliases further names the tag may be written with
     * @return this builder
     */
    public TagTypeBuilder aliases(String... aliases) {
        this.aliases = List.of(aliases);
        return this;
    }

    /**
     * @param description what the tag means
     * @return this builder
     */
    public TagTypeBuilder description(String description) {
        this.description = description;
        return this;
    }

    /**
     * @param targets the elements the tag may annotate
     * @return this builder
     */
    public TagTypeBuilder targets(MetaTarget... targets) {
        this.targets = List.of(targets);
        return this;
    }

    /**
     * @return this builder, of a tag an element may carry more than once
     */
    public TagTypeBuilder repeatable() {
        this.repeatable = true;
        return this;
    }

    /**
     * @param reason why the tag is deprecated
     * @return this builder
     */
    public TagTypeBuilder deprecated(String reason) {
        this.deprecatedReason = reason;
        return this;
    }

    /**
     * @param elements the elements that must carry the tag
     * @return this builder
     */
    public TagTypeBuilder required(MetaTarget... elements) {
        this.required = List.of(elements);
        return this;
    }

    /**
     * @param name an attribute the tag must give
     * @param type its type
     * @return this builder
     */
    public TagTypeBuilder attribute(String name, AttributeType type) {
        attributes.add(new TagAttribute(name, type, null, List.of()));
        return this;
    }

    /**
     * @param name         an attribute the tag may leave out
     * @param type         its type
     * @param defaultValue its plain value when left out
     * @param aliases      further names the attribute may be written with
     * @return this builder
     */
    public TagTypeBuilder attribute(String name, AttributeType type, Object defaultValue, String... aliases) {
        attributes.add(new TagAttribute(name, type, defaultValue, Arrays.asList(aliases)));
        return this;
    }

    /**
     * @param name    an attribute the tag must give
     * @param type    its type
     * @param aliases further names it may be written with
     * @return this builder
     */
    public TagTypeBuilder requiredAttribute(String name, AttributeType type, String... aliases) {
        attributes.add(new TagAttribute(name, type, null, Arrays.asList(aliases)));
        return this;
    }

    /**
     * @return the tag type
     */
    public TagType build() {
        return new TagType(id, name, aliases, description, targets, repeatable, deprecatedReason, attributes, required);
    }
}
