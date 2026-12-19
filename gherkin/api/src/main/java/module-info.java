/**
 * Extended Gherkin runtime and editor facade contracts on top of {@code io.pickleflow.gherkin.model}.
 */
module io.pickleflow.gherkin.api {
    requires transitive org.jspecify;
    requires transitive io.pickleflow.gherkin.model;

    exports io.pickleflow.gherkin.api;
    exports io.pickleflow.gherkin.api.docstring;
}
