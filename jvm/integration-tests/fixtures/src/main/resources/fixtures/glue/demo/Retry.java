package demo;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = {MetaTarget.SCENARIO}, aliases = {"Reintentar"}, repeatable = false)
@PolicyBy(RetryPolicy.class)
public @interface Retry {

    enum Mode {
        FAST,
        FULL
    }

    int max();

    Mode mode() default Mode.FAST;
}
