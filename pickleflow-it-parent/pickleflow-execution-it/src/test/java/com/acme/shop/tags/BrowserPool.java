package com.acme.shop.tags;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.processor.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta
@Group(strategy = Group.Strategy.POOL, concurrency = 2)
@Retention(RetentionPolicy.RUNTIME)
public @interface BrowserPool {
}
