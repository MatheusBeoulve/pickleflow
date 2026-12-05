package io.pickleflow.editor.lsp.jvm.fixtures;

import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Sample {@code @Meta} tag fixture for {@code pickleflow-lsp-jvm} tests. */
@Meta(value = "Fast", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, description = "Runs in the fast suite")
@Retention(RetentionPolicy.RUNTIME)
public @interface FastTag {

    int timeoutSeconds() default 5;
}
