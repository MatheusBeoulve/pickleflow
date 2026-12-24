package com.example.lending.support;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.ConfiguredBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** The branch a feature's loans are made at: {@code @Branch("Riverside")}. */
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, description = "The branch the loans are made at")
@ConfiguredBy(AtBranch.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Branch {

    String value();
}
