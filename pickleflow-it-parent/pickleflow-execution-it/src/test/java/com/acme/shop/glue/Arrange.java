package com.acme.shop.glue;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Step;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Step(kind = StepType.Kind.GIVEN, description = "Composed Given setup step")
public @interface Arrange {

    @AliasFor(annotation = Step.class)
    String value();
}
