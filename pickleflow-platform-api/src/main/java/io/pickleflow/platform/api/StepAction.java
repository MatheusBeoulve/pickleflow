package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;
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
     * @param values   the captured values, placeholders and expressions resolved, in order; {@code null} for an
     *                 optional capture that matched nothing
     * @param argument the step's {@link io.pickleflow.gherkin.model.DataTable DataTable} or
     *                 {@link io.pickleflow.gherkin.model.DocString DocString}, resolved, when the definition takes one
     * @throws Throwable what the method throws, or why an argument cannot be converted
     */
    void run(Lifetime lifetime, List<@Nullable String> values, @Nullable Object argument) throws Throwable;
}
