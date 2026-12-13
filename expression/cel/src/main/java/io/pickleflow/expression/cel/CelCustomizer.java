package io.pickleflow.expression.cel;

import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.runtime.CelRuntimeBuilder;

/**
 * Extension SPI for customizing CEL compiler and runtime builders used by {@link CelExpressionEngine}.
 */
@FunctionalInterface
public interface CelCustomizer {

    /**
     * Ordering priority when multiple customizers are discovered (lower runs first).
     *
     * @return customizer order
     */
    default int order() {
        return 0;
    }

    /**
     * Customizes the {@link CelCompilerBuilder} used to parse CEL expressions.
     *
     * @param builder mutable CEL compiler builder
     */
    default void customizeCompiler(CelCompilerBuilder builder) {
    }

    /**
     * Customizes the unrestricted {@link CelRuntimeBuilder}. Never invoked for {@code restricted()} evaluations.
     *
     * @param builder mutable CEL runtime builder
     */
    void customizeRuntime(CelRuntimeBuilder builder);

    /**
     * Optional hook for customizing the restricted {@link CelRuntimeBuilder} used when
     * {@link io.pickleflow.expression.api.ExpressionContext#restricted()} is {@code true}.
     *
     * @param builder mutable restricted CEL runtime builder
     */
    default void customizeRestrictedRuntime(CelRuntimeBuilder builder) {
    }
}
