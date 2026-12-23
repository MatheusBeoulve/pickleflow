package io.pickleflow.glue.model.api;

import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.platform.api.TagDefinition.Pool;
import io.pickleflow.platform.api.TagDefinition.Resource;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A {@code @Meta} tag type, with the behavior its annotation type gives it.
 *
 * @param <C>         what stands for a class
 * @param type        the tag type
 * @param declaration its annotation type
 * @param resource    the shared resource it locks, or {@code null}
 * @param pool        the pool it takes a permit of, or {@code null}
 * @param policy      its policy, or {@code null}
 * @param configurers its configurers
 * @since 0.1.0
 */
public record TagDeclaration<C>(TagType type, C declaration, @Nullable Resource resource, @Nullable Pool pool,
                                @Nullable Policy<C> policy,
                                List<Configurer<C>> configurers) {

    /**
     * @throws NullPointerException if a component that is not nullable is {@code null}
     */
    public TagDeclaration {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(declaration, "declaration");
        configurers = List.copyOf(configurers);
    }
}
