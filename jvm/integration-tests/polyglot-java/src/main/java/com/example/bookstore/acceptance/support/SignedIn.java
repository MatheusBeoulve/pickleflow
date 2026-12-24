package com.example.bookstore.acceptance.support;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.ConfiguredBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * Signs a reader in before the scenario, such as {@code @SignedIn(name = "Ana", membership = PREMIUM)}: glue that
 * takes a {@link Reader} gets them.
 */
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, description = "Signs a reader in before the scenario")
@ConfiguredBy(SignIn.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface SignedIn {

    String name() default "Ana";

    Membership membership() default Membership.READER;
}
