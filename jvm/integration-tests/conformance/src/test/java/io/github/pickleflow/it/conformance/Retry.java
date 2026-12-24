package io.github.pickleflow.it.conformance;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.platform.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** The conformance kit's {@code @Retry}: a failing scenario runs again, up to {@code attempts} times in all. */
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO},
        description = "Runs a failing scenario again, up to attempts times in all")
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {

    /** How many times the scenario runs at most. */
    int attempts();
}
