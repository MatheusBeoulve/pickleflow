package com.example.bookstore.acceptance;

import io.github.pickleflow.glue.annotation.api.DefaultConverter;
import io.github.pickleflow.glue.annotation.api.DocStringType;

import java.lang.reflect.Type;

public class ReviewTypes {

    @DocStringType("json")
    public ReviewFeed feed(String json) {
        return ReviewFeed.parse(json);
    }

    /** Ratings are written the way the store shows them, so any step can take one as a {@code {string}}. */
    @DefaultConverter
    public Object convert(Object value, Type target) {
        if (target == Rating.class && value instanceof String text) {
            return Rating.parse(text);
        }
        throw new IllegalArgumentException("cannot convert " + value + " to " + target.getTypeName());
    }
}
