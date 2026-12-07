/**
 * Pure Extended Gherkin data model, schemas, dialects, value syntax, the query language, and portable vocabulary
 * codec with zero framework dependencies.
 */
module io.pickleflow.gherkin.model {
    requires transitive org.jspecify;

    exports io.pickleflow.gherkin.model;
    exports io.pickleflow.gherkin.model.annotation;
    exports io.pickleflow.gherkin.model.dialect;
    exports io.pickleflow.gherkin.model.docstring;
    exports io.pickleflow.gherkin.model.query;
    exports io.pickleflow.gherkin.model.step;
    exports io.pickleflow.gherkin.model.tag;
    exports io.pickleflow.gherkin.model.vocabulary;
}
