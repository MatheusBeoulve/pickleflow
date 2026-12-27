package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * How the feature file writes a planned node, beyond its name, place and tags.
 *
 * @param keyword        its keyword as written, such as {@code Cenário} or {@code Given}, without the colon; empty
 *                       when not known
 * @param description    the description lines under its header, as written; empty for none
 * @param tags           its own tags as written, inherited ones left out
 * @param docString      a step's DocString, or {@code null}
 * @param rows           a step's table, row by row; empty for none
 * @param backgroundStep whether a step is a background's, run in the scenario before its own
 * @param background     the background header declared on a {@link Kind#FEATURE} or {@link Kind#RULE}, or
 *                       {@code null}
 * @since 0.1.0
 */
public record PlanSource(String keyword, String description, List<PlanTag> tags, @Nullable PlanDocString docString,
                         List<List<String>> rows, boolean backgroundStep, @Nullable PlanBackground background) {

    /** What is known of a node whose writing is not. */
    public static final PlanSource NONE = new PlanSource("", "", List.of(), null, List.of(), false, null);

    /**
     * @throws NullPointerException if a component but the DocString, background, or an element, is {@code null}
     */
    public PlanSource {
        Objects.requireNonNull(keyword, "keyword");
        Objects.requireNonNull(description, "description");
        tags = tags.isEmpty() ? List.of() : List.copyOf(tags);
        rows = rows.isEmpty() ? List.of() : rows.stream().map(List::copyOf).toList();
    }
}
