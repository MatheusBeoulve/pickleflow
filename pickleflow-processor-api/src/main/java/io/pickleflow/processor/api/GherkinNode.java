package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import org.jspecify.annotations.Nullable;

/**
 * Where a {@link StepAction} or {@link Hook} runs, in the model the runtime built from a {@link FeatureBuilder}'s calls
 * (scenarios hold the steps they run, background steps included).
 */
public interface GherkinNode {

    /**
     * @return the feature
     */
    Feature feature();

    /**
     * @return the rule, or {@code null} outside one
     */
    @Nullable Rule rule();

    /**
     * @return the scenario, or {@code null} for a feature or group
     */
    @Nullable Scenario scenario();

    /**
     * @return the step, or {@code null} for anything but a step
     */
    @Nullable StepNode step();
}
