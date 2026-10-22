package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import org.jspecify.annotations.Nullable;

/**
 * Runtime metadata about the active Gherkin scope wrapped by a {@link GlueDefinition.ScopedMiddleware}.
 */
public interface ScopeTarget {

    /**
     * @return active feature, or {@code null} at suite scope
     */
    @Nullable Feature feature();

    /**
     * @return active rule, or {@code null} outside rule-nested scenarios
     */
    @Nullable Rule rule();

    /**
     * @return active scenario, or {@code null} outside scenario/step scope
     */
    @Nullable Scenario scenario();

    /**
     * Returns the {@link io.pickleflow.gherkin.model.tag.Meta @Meta} {@link Group @Group} tag defining this
     * {@code GROUP} or {@code WORKER} bucket.
     *
     * @return grouping tag
     * @throws IllegalStateException when invoked outside a tag-grouped bucket or worker scope
     */
    Tag groupTag();

    /**
     * Looks up a required effective tag matching {@code name} or any {@code aliases} on the active target.
     *
     * @param name    primary tag name (without leading {@code @})
     * @param aliases optional alternate tag names
     * @return matched tag
     */
    Tag requireTag(String name, String... aliases);
}
