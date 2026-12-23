import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.junitxml.JUnitXmlReporter;

/**
 * JUnit XML reporter for PickleFlow runs.
 */
module io.github.pickleflow.reporting.junitxml {
    requires transitive io.github.pickleflow.reporting.api;
    requires io.github.pickleflow.reporting;
    requires java.xml;
    requires static io.avaje.spi;

    exports io.github.pickleflow.reporting.junitxml;

    provides Reporter with JUnitXmlReporter;
}
