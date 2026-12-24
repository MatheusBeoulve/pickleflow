package com.example.loans.testkit.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Runs a scenario again when it fails, for scenarios that talk to slow services: {@code @Retry(attempts = 2)}. */
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, description = "Runs a scenario again when it fails")
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {

    int attempts() default 3;
}
