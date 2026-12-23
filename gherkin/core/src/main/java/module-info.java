/**
 * The Extended Gherkin implementation: the model parser (over the syntax tree) and writer, tag syntax, outline
 * expansion, DocString validation, and surgical document edits.
 */
module io.github.pickleflow.gherkin {
    requires transitive io.github.pickleflow.gherkin.api;
    requires transitive io.github.pickleflow.gherkin.syntax;

    exports io.github.pickleflow.gherkin;
    exports io.github.pickleflow.gherkin.docstring;
    exports io.github.pickleflow.gherkin.edit;
    exports io.github.pickleflow.gherkin.parser;
    exports io.github.pickleflow.gherkin.tag;
    exports io.github.pickleflow.gherkin.writer;
}
