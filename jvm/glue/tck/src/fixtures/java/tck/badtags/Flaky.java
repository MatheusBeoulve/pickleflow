package tck.badtags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.PolicyBy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** A tag whose policy cannot be made: POLICY_BY_CLASS_INVALID. */
@Retention(RetentionPolicy.RUNTIME)
@Meta
@PolicyBy(AbstractPolicy.class)
public @interface Flaky {}
