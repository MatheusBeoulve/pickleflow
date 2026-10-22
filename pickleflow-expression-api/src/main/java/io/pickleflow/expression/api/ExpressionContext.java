package io.pickleflow.expression.api;

import java.util.Optional;

/**
 * Inputs supplied to an {@link ExpressionEngine} during evaluation: named variables, optional components/beans, and
 * whether evaluation runs in a restricted (untrusted) mode.
 */
public interface ExpressionContext {

    /**
     * Looks up a variable by name.
     *
     * @param name variable name
     * @return the variable value, or empty if absent
     */
    Optional<Object> variable(String name);

    /**
     * Looks up a named bean/component reachable from an expression.
     *
     * @param name bean name
     * @return the bean instance, or empty if none exists
     */
    Optional<Object> bean(String name);

    /**
     * Reports whether the expression originates from an untrusted source and must be restricted to safe lookups
     * without arbitrary type/constructor/static access.
     *
     * @return {@code true} if restricted evaluation is required
     */
    boolean restricted();
}
