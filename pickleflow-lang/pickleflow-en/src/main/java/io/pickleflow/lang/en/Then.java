package io.pickleflow.lang.en;

import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.processor.api.Step;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Meta-annotated {@link Step} binding restricting matching to {@code Then} (and {@code And}/{@code But}/{@code *})
 * steps.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(Then.List.class)
@Step(kind = StepType.Kind.THEN)
public @interface Then {

    /**
     * @return Cucumber expression or regular expression matching the step text
     */
    String value();

    /** Container annotation for repeated {@link Then} bindings on the same method. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        /**
         * @return declared {@link Then} bindings
         */
        Then[] value();
    }
}
