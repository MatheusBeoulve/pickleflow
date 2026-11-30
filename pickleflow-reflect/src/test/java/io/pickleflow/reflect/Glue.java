package io.pickleflow.reflect;

import io.pickleflow.annotation.api.AliasFor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A glue-like class annotation with aliased attributes, for the annotation tests. */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@interface Glue {

    @AliasFor(attribute = "value")
    Visibility visibility() default Visibility.MODULE;

    @AliasFor(attribute = "visibility")
    Visibility value() default Visibility.MODULE;

    enum Visibility {
        MODULE,
        GLOBAL
    }
}
