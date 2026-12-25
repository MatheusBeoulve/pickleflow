import io.github.pickleflow.compat.cucumber.glue.CucumberGlueDialect;
import io.github.pickleflow.compat.cucumber.glue.CucumberGuiceGlueDialect;
import io.github.pickleflow.compat.cucumber.glue.CucumberSpringGlueDialect;
import io.github.pickleflow.glue.model.api.GlueDialect;

/**
 * The Cucumber {@link GlueDialect}: {@code io.cucumber.java} step definitions, hooks and converters read as PickleFlow
 * glue through whatever backend a host reads code with. It needs neither Cucumber nor a code model of its own; the
 * glue it reads runs through the adapters of {@code pickleflow-compat-cucumber-runtime}.
 */
module io.github.pickleflow.compat.cucumber.glue {
    requires transitive io.github.pickleflow.glue.model.api;

    exports io.github.pickleflow.compat.cucumber.glue;

    provides GlueDialect with CucumberGlueDialect, CucumberSpringGlueDialect, CucumberGuiceGlueDialect;
}
