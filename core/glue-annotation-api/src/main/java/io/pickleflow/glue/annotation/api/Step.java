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
 * <pre>{@code
 * @Step("I have {int} items in my cart")
 * void itemsInCart(int count) { ... }
 *
 * @Step(value = "^the total is (\\d+)\\.(\\d{2})$", patternKind = StepType.PatternKind.REGEX)
 * void total(int units, int cents) { ... }
 *
 * @Step("the shopper registers:")
 * void register(DataTable details) { ... }
 * }</pre>
 *
 * <p>The method takes one parameter per capture of the pattern, in order (a placeholder of a step expression, or an
 * outermost capturing group of a regular expression), and may take one more, last, for the step's
 * {@link io.pickleflow.gherkin.model.DataTable DataTable} or {@link io.pickleflow.gherkin.model.DocString DocString}.
 * Which trailing block argument the method expects follows its last parameter and annotations: {@link Transpose} or a
 * {@link io.pickleflow.gherkin.model.DataTable DataTable} / {@link DataTableType} return type expects a DataTable;
 * {@link io.pickleflow.gherkin.model.DocString DocString} / {@link DocStringType} expects a DocString; when both a
 * {@code @DataTableType} and a {@code @DocStringType} convert to that return type, or when a {@link DefaultConverter}
 * converts an extra trailing parameter beyond the pattern's captures, either block argument is accepted. What the step
 * method returns is ignored. An instance method runs on the glue object of the scenario's lifetime, so the steps of one
 * scenario share its fields; a static method needs none.</p>
 *
 * <p>In a step expression, each placeholder slot also matches runtime placeholders and expressions written in the
 * project's {@link io.pickleflow.gherkin.model.ValueSyntax ValueSyntax} ({@code ${...}} and {@code #{...}} by
 * default); placeholders and expressions are evaluated at runtime before parameter conversion, while static tools match
 * them without evaluating them. A capture of a parameter type a {@link ParameterType} method declares is converted by
 * that method; a capture of a {@linkplain ParameterTypeSchema#defaults() built-in parameter type}, such as
 * {@code {int}} or {@code {string}}, becomes the type it declares. Any other argument goes to the
 * {@link DefaultConverter}: a DataTable or DocString that no {@link DataTableType} or {@link DocStringType} converts, a
 * capture whose method parameter is of another type than its parameter type declares, and a capture of a parameter type
 * that declares none ({@linkplain ParameterTypeSchema#ANY any}, as {@code {}} does). A {@link String} parameter takes a
 * captured value as it is.</p>
 *
 * <p>{@link Given}, {@link When} and {@link Then} compose it for one keyword each. Other annotations compose it the
 * same way, their attributes overriding its by {@link io.pickleflow.annotation.api.AliasFor @AliasFor}; leaving a
 * composed {@code @AliasFor} attribute at its default preserves the underlying {@code @Step} attribute value:</p>
 *
 * <pre>{@code
 * @Step(kind = StepType.Kind.GIVEN, description = "Sets the world up")
 * @Retention(RetentionPolicy.RUNTIME)
 * @Target(ElementType.METHOD)
 * public @interface Arrange {
 *     @AliasFor(annotation = Step.class)
 *     String value();
 * }
 * }</pre>
 *
 * <p>Visibility across packages and build modules follows {@link Glue}. With {@link Where} or
 * {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations on the method, its class or its package, the step
 * binds only in the scenarios they match. A non-empty {@link #deprecated()} deprecates the step, as
 * {@link Deprecated @Deprecated} on the method does without a reason.</p>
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

    /**
     * @return why the step is deprecated and what to use instead; empty, the default, when it is not
     */
    String deprecated() default "";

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
