/**
 * Cucumber compatibility: the runtime adapters that {@code io.cucumber.java} glue runs through (its
 * {@code Scenario}, {@code DataTable} and {@code DocString} types, and its default transformers), with the Cucumber
 * glue dialect, {@code io.pickleflow.cucumber.dialect}, that reads that glue.
 */
module io.pickleflow.cucumber {
    requires transitive io.pickleflow.cucumber.dialect;
    requires io.pickleflow.gherkin.model;
    requires io.pickleflow.platform.api;
    requires static org.apiguardian.api;
    requires static io.cucumber.core;
    requires static io.cucumber.java;
    requires static io.cucumber.datatable;
    requires static io.cucumber.docstring;

    exports io.pickleflow.cucumber;
}
