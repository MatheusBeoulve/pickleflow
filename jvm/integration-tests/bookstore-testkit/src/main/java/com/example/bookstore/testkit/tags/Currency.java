package com.example.bookstore.testkit.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.ConfiguredBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * The currency the store sells in, such as {@code @Currency("EUR")} on a feature or a scenario; US dollars otherwise.
 */
@Meta(description = "The currency the store sells in")
@ConfiguredBy(CurrencyConfigurer.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Currency {

    /** Its ISO 4217 code. */
    String value();
}
