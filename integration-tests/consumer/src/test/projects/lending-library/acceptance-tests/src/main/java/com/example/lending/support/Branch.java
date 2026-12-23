package com.example.lending.support;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.indexer.api.ConfiguredBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** The branch a feature's loans are made at: {@code @Branch("Riverside")}. */
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, description = "The branch the loans are made at")
@ConfiguredBy(AtBranch.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Branch {

    String value();
}
