package com.example.bookstore.acceptance.support;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Step;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A step a moderator takes: a {@code When} step, named for what it is in the team's glue. */
@Step(kind = StepType.Kind.WHEN)
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ModeratorAction {

    @AliasFor(annotation = Step.class)
    String value();
}
