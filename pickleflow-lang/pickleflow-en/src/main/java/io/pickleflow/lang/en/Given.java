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
 * Meta-annotated {@link Step} binding restricting matching to {@code Given} (and {@code And}/{@code But}/{@code *})
 * steps.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(Given.List.class)
@Step(kind = StepType.Kind.GIVEN)
public @interface Given {

    /**
     * @return Cucumber expression or regular expression matching the step text
     */
    String value();

    /** Container annotation for repeated {@link Given} bindings on the same method. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface List {
        /**
         * @return declared {@link Given} bindings
         */
        Given[] value();
    }
}
