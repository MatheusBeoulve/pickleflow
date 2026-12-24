package io.github.pickleflow.it.conformance;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.platform.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** The conformance kit's {@code @Browser}: what carries it takes one of a pool of 2 browsers while it runs. */
@Meta(description = "Takes one of a pool of 2 browsers while it runs")
@Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = 2)
@Retention(RetentionPolicy.RUNTIME)
public @interface Browser {
}
