package io.pickleflow.editor.lsp.jvm.jarfixtures;

import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Glue;

/** Reusable library glue exposed from external JARs. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class LibraryGlueFixture {

    @Given("library glue step")
    public void libraryStep() {
    }
}
