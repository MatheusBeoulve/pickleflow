package tck.tags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A tag with a policy. */
@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = MetaTarget.SCENARIO, aliases = "Again")
@PolicyBy(value = RetryPolicy.class, order = 3)
public @interface Retry {

    /** How a retry runs again. */
    enum Mode {
        /** Only the scenario. */
        FAST,
        /** With its arounds. */
        FULL
    }

    int max();

    Mode mode() default Mode.FAST;
}
