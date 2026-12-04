package io.pickleflow.glue.annotation.api;

import io.pickleflow.gherkin.model.step.StepType;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a Java method (directly or via a meta-annotated step annotation) to an Extended Gherkin step
 * definition schema ({@link StepType}).
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Repeatable(Step.List.class)
public @interface Step {

    /**
     * @return step expression (text with the vocabulary's parameter placeholders, such as {@code {int}}) or regular
     *         expression matching the step text, or empty on meta-annotations
     */
    String value() default "";

    /**
     * Restricts matching to a canonical step keyword kind; defaults to {@link StepType.Kind#ANY}.
     *
     * @return accepted step keyword kind
     */
    StepType.Kind kind() default StepType.Kind.ANY;

    /**
     * @return human-readable description exported into vocabulary schemas for editor hovers and completions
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
