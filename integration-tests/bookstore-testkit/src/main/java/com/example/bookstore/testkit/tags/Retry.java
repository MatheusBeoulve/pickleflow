package com.example.bookstore.testkit.tags;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.indexer.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * Runs a scenario again when it fails an assertion, for scenarios that talk to services which are sometimes slow to
 * answer: {@code @Retry} or {@code @Retry(attempts = 5)}.
 */
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO},
        description = "Runs a scenario again when it fails an assertion")
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {

    /** How many times to run the scenario at most. */
    int attempts() default 3;
}
