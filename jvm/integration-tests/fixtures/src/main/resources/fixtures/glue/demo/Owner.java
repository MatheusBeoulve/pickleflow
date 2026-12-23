package demo;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO})
public @interface Owner {

    String team();

    Contact contact();

    double budget() default 0.0;

    boolean active() default true;
}
