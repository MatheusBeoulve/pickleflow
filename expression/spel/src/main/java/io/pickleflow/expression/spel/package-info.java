/**
 * Spring Expression Language (SpEL) backing for {@link io.pickleflow.expression.api.ExpressionEngine}.
 *
 * <p>Expressions are restricted by default: they are evaluated with a {@code SimpleEvaluationContext}, so a
 * specification can use variables, literals, operators and read-only property and map access, but cannot reference
 * Java types, call constructors, use reflection or reach Spring beans ({@code #{T(java.lang.Runtime).getRuntime()}}
 * and {@code #{@idGenerator.nextKey(...)}} are rejected). A project that needs the full language sets the
 * configuration property {@code pickleflow.expression.restricted=false}; its feature files are then code, to be
 * reviewed like source changes.</p>
 */
@NullMarked
package io.pickleflow.expression.spel;

import org.jspecify.annotations.NullMarked;
