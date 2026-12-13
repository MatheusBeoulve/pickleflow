package io.pickleflow.it.standalone;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.processor.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    int max() default 2;
}
