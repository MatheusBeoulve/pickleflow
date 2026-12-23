/**
 * Extended Gherkin runtime and editor facade contracts on top of {@code io.github.pickleflow.gherkin.model}.
 */
module io.github.pickleflow.gherkin.api {
    requires transitive org.jspecify;
    requires transitive io.github.pickleflow.gherkin.model;

    exports io.github.pickleflow.gherkin.api;
    exports io.github.pickleflow.gherkin.api.docstring;
}
