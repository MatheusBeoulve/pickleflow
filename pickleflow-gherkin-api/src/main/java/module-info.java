/**
 * Extended Gherkin runtime and editor facade contracts on top of {@code io.pickleflow.gherkin.model} and
 * {@code io.pickleflow.expression.api}.
 */
module io.pickleflow.gherkin.api {
    requires transitive org.jspecify;
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.expression.api;

    exports io.pickleflow.gherkin.api;
    exports io.pickleflow.gherkin.api.docstring;
    exports io.pickleflow.gherkin.api.query;
    exports io.pickleflow.gherkin.api.value;
}
