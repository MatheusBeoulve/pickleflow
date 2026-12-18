/**
 * The Extended Gherkin syntax: tokens and lossless syntax trees of Gherkin text, read without failing, and their
 * analysis against a project's vocabulary (dialects, tag types, DocString languages), for editors, language servers
 * and the model parser.
 */
module io.pickleflow.gherkin.syntax {
    requires transitive io.pickleflow.gherkin.api;
    requires transitive io.pickleflow.interchange;

    exports io.pickleflow.gherkin.syntax;
    exports io.pickleflow.gherkin.syntax.interchange;
    exports io.pickleflow.gherkin.syntax.tag;
}
