package demo;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, deprecatedReason = "Use @Smoke instead")
public @interface LegacyTag {
}
