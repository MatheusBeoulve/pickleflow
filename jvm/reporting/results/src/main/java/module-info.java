import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.results.ResultsReporter;

/**
 * Reporter writing a PickleFlow run's results as newline-delimited JSON, in the interchange format.
 */
module io.github.pickleflow.reporting.results {
    requires transitive io.github.pickleflow.reporting.api;
    requires io.github.pickleflow.interchange;
    requires static io.avaje.spi;

    exports io.github.pickleflow.reporting.results;

    provides Reporter with ResultsReporter;
}
