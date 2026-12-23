/**
 * The Extended Gherkin syntax: tokens and lossless syntax trees of Gherkin text, read without failing, and their
 * analysis against a project's vocabulary (dialects, tag types, DocString languages), for editors, language servers
 * and the model parser.
 */
module io.github.pickleflow.gherkin.syntax {
    requires transitive io.github.pickleflow.gherkin.api;

    exports io.github.pickleflow.gherkin.syntax;
    exports io.github.pickleflow.gherkin.syntax.tag;
}
