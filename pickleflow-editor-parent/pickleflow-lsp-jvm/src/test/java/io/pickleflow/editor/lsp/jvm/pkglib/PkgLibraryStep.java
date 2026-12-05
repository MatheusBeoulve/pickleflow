package io.pickleflow.editor.lsp.jvm.pkglib;

import io.pickleflow.glue.annotation.api.Given;

/** Step class inheriting {@code @Glue(visibility = LIBRARY)} from its package. */
public class PkgLibraryStep {

    @Given("package library step")
    public void packageStep() {
    }
}
