import io.github.pickleflow.compat.cucumber.runtime.CucumberFailures;
import io.github.pickleflow.platform.api.FailureClassifier;

/**
 * Cucumber compatibility: the runtime adapters that {@code io.cucumber.java} glue runs through (its
 * {@code Scenario}, {@code DataTable} and {@code DocString} types, and its default transformers), with the Cucumber
 * glue dialect, {@code io.github.pickleflow.compat.cucumber.glue}, that reads that glue.
 */
module io.github.pickleflow.compat.cucumber.runtime {
    requires transitive io.github.pickleflow.compat.cucumber.glue;
    requires io.github.pickleflow.gherkin.model;
    requires io.github.pickleflow.platform.api;
    requires static org.apiguardian.api;
    requires static io.cucumber.core;
    requires static io.cucumber.java;
    requires static io.cucumber.datatable;
    requires static io.cucumber.docstring;
    requires static io.cucumber.spring;
    requires static spring.beans;
    requires static spring.context;
    requires static spring.core;
    requires static spring.test;

    exports io.github.pickleflow.compat.cucumber.runtime;

    provides FailureClassifier with CucumberFailures;
}
