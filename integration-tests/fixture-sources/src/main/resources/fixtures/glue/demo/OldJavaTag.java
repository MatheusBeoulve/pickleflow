package demo;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Deprecated
@Retention(RetentionPolicy.RUNTIME)
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
public @interface OldJavaTag {
}
