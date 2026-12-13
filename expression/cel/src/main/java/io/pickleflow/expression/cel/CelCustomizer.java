package io.pickleflow.expression.cel;

import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.runtime.CelRuntimeBuilder;

/**
 * Extension SPI for customizing CEL compiler and runtime builders used by {@link CelExpressionEngine}.
 */
@FunctionalInterface
public interface CelCustomizer {

    /**
     * Ordering priority when multiple customizers are discovered (lower runs first and takes precedence on conflicting
     * CEL function bindings, matching CEL's planner runtime binding resolution).
     *
     * @return customizer order
     */
    default int order() {
        return 0;
    }

    /**
     * Customizes the unrestricted {@link CelCompilerBuilder} used to parse dynamically typed CEL expressions (for
     * macros, parser options, or syntax extensions; static type-checking is not executed against dynamic
     * {@link io.pickleflow.expression.api.ExpressionContext} variables). Never invoked for {@code restricted()}
     * evaluations.
     *
     * @param builder mutable CEL compiler builder
     */
    default void customizeCompiler(CelCompilerBuilder builder) {
    }

    /**
     * Optional hook for customizing the restricted {@link CelCompilerBuilder} used when
     * {@link io.pickleflow.expression.api.ExpressionContext#restricted()} is {@code true}.
     *
     * @param builder mutable restricted CEL compiler builder
     */
    default void customizeRestrictedCompiler(CelCompilerBuilder builder) {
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
