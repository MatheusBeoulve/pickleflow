package io.github.pickleflow.glue.model.api;

import java.util.List;

/**
 * The glue read from a {@link GlueBackend}: what reaches the features of what is being read, in a deterministic
 * order (classes by binary name, methods by name and erased parameter types).
 *
 * @param <C>         what stands for a class
 * @param <M>         what stands for a method
 * @param steps       the step definitions
 * @param converters  the converters
 * @param hooks       the hooks
 * @param observers   the observers
 * @param tags        the {@code @Meta} tag types
 * @param configurers the configurers named outside tag types, on glue classes and methods
 * @param localGlue   the classes of what is being read ({@link GlueBackend.Origin#LOCAL}) declaring glue
 * @param localTags   the tag types of what is being read
 * @param problems    what is wrong with the glue, which is left out
 * @param brokenSteps the step definitions refused because only converters their reach does not cover can bind
 *                    them, each with a problem saying so: left out like the rest, but known, for an editor to show
 * @since 0.1.0
 */
public record Glue<C, M>(List<GlueStep<C, M>> steps, List<Converter<C, M>> converters, List<Hook<C, M>> hooks,
                         List<Observer<C, M>> observers, List<TagDeclaration<C>> tags,
                         List<Configurer<C>> configurers, List<C> localGlue, List<C> localTags,
                         List<GlueProblem<C, M>> problems, List<GlueStep<C, M>> brokenSteps) {

    /**
     * @throws NullPointerException if a list or an element is {@code null}
     */
    public Glue {
        steps = List.copyOf(steps);
        converters = List.copyOf(converters);
        hooks = List.copyOf(hooks);
        observers = List.copyOf(observers);
        tags = List.copyOf(tags);
        configurers = List.copyOf(configurers);
        localGlue = List.copyOf(localGlue);
        localTags = List.copyOf(localTags);
        problems = List.copyOf(problems);
        brokenSteps = List.copyOf(brokenSteps);
    }
}
