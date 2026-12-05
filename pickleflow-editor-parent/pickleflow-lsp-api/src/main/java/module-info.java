/**
 * Service provider interface for supplying Extended Gherkin vocabularies and declaration locations to the PickleFlow
 * language server.
 */
module io.pickleflow.editor.lsp.api {
    requires transitive io.pickleflow.gherkin.model;

    exports io.pickleflow.editor.lsp.api;
}
