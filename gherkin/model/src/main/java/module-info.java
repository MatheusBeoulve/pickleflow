/**
 * Pure Extended Gherkin data model, schemas, dialects, value syntax, the query language, and portable vocabulary
 * codec with zero framework dependencies.
 */
module io.github.pickleflow.gherkin.model {
    requires transitive org.jspecify;

    exports io.github.pickleflow.gherkin.model;
    exports io.github.pickleflow.gherkin.model.dialect;
    exports io.github.pickleflow.gherkin.model.docstring;
    exports io.github.pickleflow.gherkin.model.query;
    exports io.github.pickleflow.gherkin.model.step;
    exports io.github.pickleflow.gherkin.model.tag;
    exports io.github.pickleflow.gherkin.model.vocabulary;
}
