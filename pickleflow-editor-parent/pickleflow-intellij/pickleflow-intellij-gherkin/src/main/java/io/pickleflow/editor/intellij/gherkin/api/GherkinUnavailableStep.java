package io.pickleflow.editor.intellij.gherkin.api;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;

/**
 * A step definition that exists but that a feature cannot use, so that a step it would match is not reported as
 * having no definition at all.
 *
 * @param stepType       the definition, as it would be in the vocabulary
 * @param parameterTypes the parameter types its pattern is read with: the ones its author wrote it against, even those
 *                       that cannot serve it
 * @param unavailability why it cannot be used, and the fixes
 */
public record GherkinUnavailableStep(@NotNull StepType stepType,
                                     @NotNull List<ParameterTypeSchema> parameterTypes,
                                     @NotNull GherkinGlueUnavailability unavailability) {

    public GherkinUnavailableStep {
        Objects.requireNonNull(stepType, "stepType");
        parameterTypes = List.copyOf(parameterTypes);
        Objects.requireNonNull(unavailability, "unavailability");
    }
}
