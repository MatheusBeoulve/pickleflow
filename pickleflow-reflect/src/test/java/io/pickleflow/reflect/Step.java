package io.pickleflow.reflect;

import io.pickleflow.annotation.api.AliasFor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A step-like annotation with two aliased attributes, for the annotation tests. */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Repeatable(Step.List.class)
@interface Step {

    @AliasFor(attribute = "pattern")
    String value() default "";

    @AliasFor(attribute = "value")
    String pattern() default "";

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface List {
        Step[] value();
    }
}
