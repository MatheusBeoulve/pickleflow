import io.pickleflow.cucumber.CucumberBytecodeGlueSource;
import io.pickleflow.indexer.BytecodeGlueSource;

/**
 * Cucumber compatibility {@link BytecodeGlueSource} and runtime adapters for {@code io.cucumber.java} step definitions,
 * lifecycle hooks, parameter/table/DocString converters, and {@code Scenario}/{@code DataTable}/{@code DocString}
 * types.
 */
module io.pickleflow.cucumber {
    requires io.pickleflow.indexer.api;
    requires io.pickleflow.gherkin.model;
    requires io.pickleflow.platform.api;
    requires static io.pickleflow.indexer;
    requires static org.jboss.jandex;
    requires static io.avaje.spi;
    requires static org.apiguardian.api;
    requires static io.cucumber.core;
    requires static io.cucumber.java;
    requires static io.cucumber.datatable;
    requires static io.cucumber.docstring;

    exports io.pickleflow.cucumber;

    provides BytecodeGlueSource with CucumberBytecodeGlueSource;
}
