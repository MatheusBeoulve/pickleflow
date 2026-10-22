package io.pickleflow.starter.test;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.processor.api.Group;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@Group(strategy = Group.Strategy.SERIAL)
@Retention(RetentionPolicy.RUNTIME)
public @interface ResourceLock {
    String value() default "";
}
