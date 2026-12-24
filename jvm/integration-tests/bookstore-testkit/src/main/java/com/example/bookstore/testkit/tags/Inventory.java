package com.example.bookstore.testkit.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.SharedResource;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * A scenario using the shared warehouse inventory: one that changes it runs alone, ones that only read it run
 * together. {@code @Inventory} changes it; {@code @Inventory(READ)} only reads it.
 */
@Meta(description = "Uses the shared warehouse inventory")
@SharedResource(value = "warehouse-inventory", accessAttribute = "value")
@Retention(RetentionPolicy.RUNTIME)
public @interface Inventory {

    /** How a scenario uses the inventory. */
    enum Access { READ, WRITE }

    Access value() default Access.WRITE;
}
