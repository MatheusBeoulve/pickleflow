package com.acme.shop.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@Retention(RetentionPolicy.RUNTIME)
public @interface Smoke {
}
