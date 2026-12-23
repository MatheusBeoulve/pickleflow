package com.acme.shop.glue;

import io.github.pickleflow.glue.annotation.api.Where;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Where("@Smoke")
@Retention(RetentionPolicy.RUNTIME)
public @interface SmokeWhere {
}
