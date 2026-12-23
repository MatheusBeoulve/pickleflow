package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Runs a step definition's method, given what a step matching it captured and passes it.
 *
 * @since 0.1.0
 */
@FunctionalInterface
public interface StepAction {

    /**
     * @param lifetime the scenario's lifetime, holding the glue object
     * @param values   the captured values, in order; {@code null} for an optional capture that matched nothing
     * @param argument the step's {@link io.github.pickleflow.gherkin.model.DataTable DataTable} or
     *                 {@link io.github.pickleflow.gherkin.model.DocString DocString}, when the definition takes one
     * @throws Throwable what the method throws, or why an argument cannot be converted
     */
    void run(Lifetime lifetime, List<@Nullable String> values, @Nullable Object argument) throws Throwable;
}
