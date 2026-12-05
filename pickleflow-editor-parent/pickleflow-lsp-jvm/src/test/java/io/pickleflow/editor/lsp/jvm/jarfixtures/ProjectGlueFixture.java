package io.pickleflow.editor.lsp.jvm.jarfixtures;

import io.pickleflow.glue.annotation.api.Given;

/** Project-local glue (default visibility) that must not leak when scanned from an external JAR. */
public class ProjectGlueFixture {

    @Given("project glue step")
    public void projectStep() {
    }
}
