import io.pickleflow.reporting.api.Reporter;
import io.pickleflow.reporting.junitxml.JUnitXmlReporter;

/**
 * JUnit XML reporter for PickleFlow runs.
 */
module io.pickleflow.reporting.junitxml {
    requires transitive io.pickleflow.reporting.api;
    requires java.xml;
    requires static io.avaje.spi;

    exports io.pickleflow.reporting.junitxml;

    provides Reporter with JUnitXmlReporter;
}
