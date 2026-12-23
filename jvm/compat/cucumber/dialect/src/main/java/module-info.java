import io.pickleflow.cucumber.dialect.CucumberGlueDialect;
import io.pickleflow.glue.model.api.GlueDialect;

/**
 * The Cucumber {@link GlueDialect}: {@code io.cucumber.java} step definitions, hooks and converters read as PickleFlow
 * glue through whatever backend a host reads code with. It needs neither Cucumber nor a code model of its own; the
 * glue it reads runs through the adapters of {@code pickleflow-compat-cucumber-runtime}.
 */
module io.pickleflow.cucumber.dialect {
    requires transitive io.pickleflow.glue.model.api;

    exports io.pickleflow.cucumber.dialect;

    provides GlueDialect with CucumberGlueDialect;
}
