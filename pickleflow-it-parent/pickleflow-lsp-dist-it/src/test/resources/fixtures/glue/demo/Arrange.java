package demo;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Step;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Step(kind = StepType.Kind.GIVEN, description = "Composed Given step")
public @interface Arrange {

    @AliasFor(annotation = Step.class)
    String value();
}
