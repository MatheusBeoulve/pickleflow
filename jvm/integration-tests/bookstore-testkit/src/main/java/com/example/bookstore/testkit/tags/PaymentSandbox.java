package com.example.bookstore.testkit.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A scenario paying through the payment provider's sandbox, which takes two connections at a time. */
@Meta(description = "Pays through the payment provider's sandbox")
@Group(value = "payment-sandbox", strategy = Group.Strategy.POOL, concurrency = 2)
@Retention(RetentionPolicy.RUNTIME)
public @interface PaymentSandbox {}
