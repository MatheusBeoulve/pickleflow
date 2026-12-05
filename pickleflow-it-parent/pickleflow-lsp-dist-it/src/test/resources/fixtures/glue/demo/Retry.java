package demo;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = {MetaTarget.SCENARIO}, aliases = {"Reintentar"}, repeatable = false)
public @interface Retry {

    enum Mode {
        FAST,
        FULL
    }

    int max();

    Mode mode() default Mode.FAST;
}
