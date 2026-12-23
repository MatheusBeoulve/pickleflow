package tck.badtags;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * A tag whose @Meta cannot be read: required on every feature, yet written only on scenarios, which features enclose
 * (META_UNREADABLE).
 */
@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = MetaTarget.SCENARIO, required = MetaTarget.FEATURE)
public @interface Unreadable {}
