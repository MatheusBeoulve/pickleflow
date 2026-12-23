package io.github.pickleflow.glue.annotation.api;

import io.github.pickleflow.annotation.api.AliasFor;
import io.github.pickleflow.gherkin.model.step.StepType;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@link Step} that matches only {@code Then} steps, and the {@code And}, {@code But} and {@code *} steps after
 * them: {@code @Then("...")} is {@code @Step(value = "...", kind = StepType.Kind.THEN)}. To bind a method to several
 * patterns, repeat {@link Step}.
 *
 * <pre>{@code
 * @Then("the receipt shows {cents}")
 * void receiptShows(long cents) {
 *     assertEquals(cents, receipt.total());
 * }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Step(kind = StepType.Kind.THEN)
public @interface Then {

    /**
     * @return the pattern of the steps it binds, read as {@link #patternKind()} says
     */
    @AliasFor(annotation = Step.class)
    String value();

    /**
     * @return how {@link #value()} is read: a step expression (the default) or a regular expression
     */
    @AliasFor(annotation = Step.class)
    StepType.PatternKind patternKind() default StepType.PatternKind.EXPRESSION;

    /**
     * @return a human-readable description of the step
     */
    @AliasFor(annotation = Step.class)
    String description() default "";

    /**
     * @return why the step is deprecated and what to use instead; empty, the default, when it is not
     */
    @AliasFor(annotation = Step.class)
    String deprecated() default "";
}
