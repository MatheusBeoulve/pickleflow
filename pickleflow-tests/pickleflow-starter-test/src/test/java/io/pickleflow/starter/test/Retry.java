package io.pickleflow.starter.test;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.SCENARIO})
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    int maxAttempts() default 1;
}
