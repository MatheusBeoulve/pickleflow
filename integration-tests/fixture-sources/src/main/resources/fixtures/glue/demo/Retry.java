package demo;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.indexer.api.PolicyBy;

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
