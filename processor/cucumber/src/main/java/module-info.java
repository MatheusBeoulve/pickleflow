import io.pickleflow.processor.api.GlueSource;
import io.pickleflow.processor.cucumber.CucumberGlueSource;

/**
 * Cucumber compatibility {@link GlueSource} and runtime adapters for {@code io.cucumber.java} step definitions,
 * lifecycle hooks, parameter/table/DocString converters, and {@code Scenario}/{@code DataTable}/{@code DocString}
 * types.
 */
module io.pickleflow.processor.cucumber {
    requires java.compiler;
    requires io.pickleflow.processor.api;
    requires io.pickleflow.gherkin.model;
    requires io.pickleflow.platform.api;
    requires static io.avaje.spi;
    requires static org.apiguardian.api;
    requires static io.cucumber.core;
    requires static io.cucumber.java;
    requires static io.cucumber.datatable;
    requires static io.cucumber.docstring;

    exports io.pickleflow.processor.cucumber;

    provides GlueSource with CucumberGlueSource;
}
