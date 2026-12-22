package io.pickleflow.editor.intellij.gherkin.api;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Glue that configures each run of the features, rules or scenarios it binds to, before their hooks wrap it: a
 * configurer the feature can be run with. It binds either by a tag or by a query.
 *
 * <ul>
 *   <li>Bound by a tag, it configures each feature, rule and scenario carrying a tag of that type as its own, not
 *       one it inherits; an outline's Examples' tags are its rows' own. {@code where} narrows them further.</li>
 *   <li>Bound by a query, it configures the scenarios {@code where} selects.</li>
 * </ul>
 *
 * @param id        identifies it to {@link GherkinGlueSnapshot#configurerResolver()}
 * @param tagTypeId the {@code TagType.id()} of the tag binding it, or {@code null} for one bound by a query
 * @param order     its order among the configurers of one node, lower outermost
 * @param where     the query expression selecting the nodes it configures, {@code ""} for every node it binds to
 * @param label     what names it to a person, such as {@code SpringTestConfigurer}
 */
public record GherkinConfigurer(@NotNull String id,
                                @Nullable String tagTypeId,
                                int order,
                                @NotNull String where,
                                @NotNull String label) {

    public GherkinConfigurer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(where, "where");
        Objects.requireNonNull(label, "label");
    }
}
