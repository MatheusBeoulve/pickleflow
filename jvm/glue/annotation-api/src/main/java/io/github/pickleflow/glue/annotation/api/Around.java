package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs the annotated glue method around each lifetime of a scope, such as each scenario, or around each step: the
 * method receives the wrapped execution as a parameter, of the type the runtime passes, and decides when or whether
 * it proceeds, so setup and teardown share one method (and one {@code try}/{@code finally}). The glue object it runs
 * on is the one of that same lifetime; around a step, which opens none, the scenario's. Narrowed to some nodes with
 * {@link Where} or {@link io.github.pickleflow.gherkin.annotation.api.Meta @Meta} tag annotations declared alongside
 * it.
 *
 * <p>Can be meta-annotated, to compose a shorter annotation for a scope used often; leaving a composed
 * {@link io.github.pickleflow.annotation.api.AliasFor @AliasFor} attribute at its default preserves the underlying
 * {@code @Around} attribute value:</p>
 *
 * <pre>{@code
 * @Around(scope = "scenario")
 * @Retention(RetentionPolicy.RUNTIME)
 * @Target(ElementType.METHOD)
 * public @interface AroundScenario {
 *     @AliasFor(annotation = Around.class)
 *     int order() default 0;
 * }
 *
 * @AroundScenario
 * @Where("@db")
 * void inTransaction(... scenario) throws Throwable {
 *     try (var tx = database.begin()) {
 *         scenario.proceed();
 *     }
 * }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Repeatable(Around.List.class)
public @interface Around {

    /**
     * @return the name of the scope whose every lifetime the method wraps, such as {@code scenario}, or {@code step}
     *         to wrap each step of the scenarios it applies to; which scopes exist is the runtime's to say, and a name
     *         no scope has is an error, not a method that never runs
     */
    String scope();

    /**
     * @return ordering priority among the methods wrapping the same lifetime (lower wraps outermost)
     */
    int order() default 0;

    /** Container annotation for repeated {@link Around} bindings on the same method or annotation type. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface List {
        /**
         * @return declared {@link Around} bindings
         */
        Around[] value();
    }
}
