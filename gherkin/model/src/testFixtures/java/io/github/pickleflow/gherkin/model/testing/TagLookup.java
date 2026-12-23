package io.github.pickleflow.gherkin.model.testing;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A tag's values as a host binds them, without the host: the nearest of an element's effective tags written with one
 * of a type's names, and the plain values it gives.
 */
public final class TagLookup {

    private TagLookup() {}

    /**
     * @param target a query target
     * @param type   a tag type
     * @return the plain values of the nearest of the target's effective tags named by one of the type's names that
     *         fits it, as {@link TagValues#values(TagType, Tag)} gives them; empty when none does
     */
    public static Optional<Map<String, Object>> nearest(QueryTarget target, TagType type) {
        for (List<Tag> level : EffectiveTags.levels(target.feature(), target.rule().orElse(null),
                target.scenario().orElse(null))) {
            for (Tag tag : level) {
                if (type.names().stream().anyMatch(tag::matchesName)) {
                    try {
                        return Optional.of(TagValues.values(type, tag));
                    } catch (RuntimeException e) {
                        // a tag that does not fit counts as absent; try the others
                    }
                }
            }
        }
        return Optional.empty();
    }
}
