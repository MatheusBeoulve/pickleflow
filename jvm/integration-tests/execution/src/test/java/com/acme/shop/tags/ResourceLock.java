package com.acme.shop.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.SharedResource;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(repeatable = true)
@SharedResource(accessAttribute = "mode")
@Retention(RetentionPolicy.RUNTIME)
public @interface ResourceLock {

    enum Mode { READ, WRITE }

    String value();

    Mode mode() default Mode.WRITE;
}
