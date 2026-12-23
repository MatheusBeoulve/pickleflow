import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.console.ConsoleReporter;

/**
 * Console summary reporter for PickleFlow runs.
 */
module io.github.pickleflow.reporting.console {
    requires transitive io.github.pickleflow.reporting.api;
    requires io.github.pickleflow.reporting;
    requires static io.avaje.spi;

    exports io.github.pickleflow.reporting.console;

    provides Reporter with ConsoleReporter;
}
