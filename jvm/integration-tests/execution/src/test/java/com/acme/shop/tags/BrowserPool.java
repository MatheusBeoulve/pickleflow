package com.acme.shop.tags;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.indexer.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta
@Group(strategy = Group.Strategy.POOL, concurrency = 2)
@Retention(RetentionPolicy.RUNTIME)
public @interface BrowserPool {
}
