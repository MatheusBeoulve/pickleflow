package io.pickleflow.glue.annotation.api;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a Java method to a step definition ({@link StepType}): the steps its pattern matches run the method.
 *
 * <p>The method takes one parameter per capture of the pattern, in order (a placeholder of a step expression, or an
 * outermost capturing group of a regular expression), and may take one more, last, for the step's
 * {@link io.pickleflow.gherkin.model.DataTable DataTable} or {@link io.pickleflow.gherkin.model.DocString DocString},
 * which a parameter of that very type takes as it is.</p>
 *
 * <p>A capture of a parameter type a {@link ParameterType} method declares is converted by that method; a capture of a
 * {@linkplain ParameterTypeSchema#defaults() built-in parameter type}, such as {@code {int}} or {@code {string}},
 * becomes the type it declares. Any other argument goes to the {@link DefaultConverter}: a DataTable or DocString
 * that no {@link DataTableType} or {@link DocStringType} converts, a capture whose method parameter is of another type
 * than its parameter type declares, and a capture of a parameter type that declares none
 * ({@linkplain ParameterTypeSchema#ANY any}, as {@code {}} does). A {@link String} parameter takes a captured value as
 * it is.</p>
 *
 * <p>Can be meta-annotated, to compose an annotation for a kind of step, whose attributes override this one's by
 * {@link io.pickleflow.annotation.api.AliasFor @AliasFor}:</p>
 *
 * <pre>{@code
 * @Step(kind = StepType.Kind.GIVEN)
 * @Retention(RetentionPolicy.RUNTIME)
 * @Target(ElementType.METHOD)
 * public @interface Given {
 *     @AliasFor(annotation = Step.class)
 *     String value();
 * }
 *
 * @Given("a cart worth {cents}")
 * void seedCart(long cents) { ... }
 * }</pre>
 *
 * <p>With {@link Where} or {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations on the method, its class
 * or its package, the step binds only in the scenarios they match. {@link Deprecated @Deprecated} on the method
 * deprecates the step.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Repeatable(Step.List.class)
public @interface Step {

    /**
     * @return the pattern of the steps it binds, read as {@link #patternKind()} says; required where {@code @Step}
     *         annotates a method, and empty on an annotation composing a kind of step, which an attribute of its own
     *         sets
     */
    String value() default "";

    /**
     * @return how {@link #value()} is read: a step expression (the default) or a regular expression
     */
    StepType.PatternKind patternKind() default StepType.PatternKind.EXPRESSION;

    /**
     * @return which steps it matches, by their keyword: any (the default), or only {@code Given}, {@code When} or
     *         {@code Then} steps
     */
    StepType.Kind kind() default StepType.Kind.ANY;

    /**
     * @return a human-readable description of the step
     */
    String description() default "";

    /** Container annotation for repeated {@link Step} bindings on the same method or annotation type. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface List {

        /**
         * @return declared step bindings
         */
        Step[] value();
    }
}
