package com.acme.shop.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta
@Group(strategy = Group.Strategy.POOL, concurrency = 2)
@Retention(RetentionPolicy.RUNTIME)
public @interface BrowserPool {
}
