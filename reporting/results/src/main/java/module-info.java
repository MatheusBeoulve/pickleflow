import io.pickleflow.reporting.api.Reporter;
import io.pickleflow.reporting.results.ResultsReporter;

/**
 * Reporter writing a PickleFlow run's results as newline-delimited JSON, in the interchange format.
 */
module io.pickleflow.reporting.results {
    requires transitive io.pickleflow.reporting.api;
    requires io.pickleflow.interchange;
    requires static io.avaje.spi;

    exports io.pickleflow.reporting.results;

    provides Reporter with ResultsReporter;
}
