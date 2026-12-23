package io.github.pickleflow.platform.api;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A parameter type step patterns may name, replacing a built-in one of the same placeholder.
 *
 * @param schema         its placeholder and what it matches
 * @param featurePackage the package of the features it applies to, or {@code null} for all (see
 *                       {@link ExecutableSpecification})
 * @since 0.1.0
 */
public record ParameterTypeDefinition(ParameterTypeSchema schema, @Nullable String featurePackage) {

    /**
     * @throws NullPointerException if {@code schema} is {@code null}
     */
    public ParameterTypeDefinition {
        Objects.requireNonNull(schema, "schema");
    }
}
