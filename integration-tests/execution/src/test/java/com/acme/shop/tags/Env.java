package com.acme.shop.tags;

import io.pickleflow.gherkin.annotation.api.Meta;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta
@Retention(RetentionPolicy.RUNTIME)
public @interface Env {

    String value();
}
