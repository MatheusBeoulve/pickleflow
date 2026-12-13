/**
 * The Extended Gherkin implementation: the model parser (over the syntax tree) and writer, tag syntax, outline
 * expansion, placeholders and expressions, DocString validation, and surgical document edits.
 */
module io.pickleflow.gherkin {
    requires transitive io.pickleflow.gherkin.api;
    requires transitive io.pickleflow.gherkin.syntax;

    exports io.pickleflow.gherkin;
    exports io.pickleflow.gherkin.docstring;
    exports io.pickleflow.gherkin.edit;
    exports io.pickleflow.gherkin.parser;
    exports io.pickleflow.gherkin.tag;
    exports io.pickleflow.gherkin.value;
    exports io.pickleflow.gherkin.writer;
}
