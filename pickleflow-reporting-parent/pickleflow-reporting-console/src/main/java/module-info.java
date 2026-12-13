import io.pickleflow.reporting.api.ReporterFactory;
import io.pickleflow.reporting.console.ConsoleReporterFactory;

/**
 * Console summary reporter for PickleFlow runs.
 */
module io.pickleflow.reporting.console {
    requires transitive io.pickleflow.reporting.api;
    requires static io.avaje.spi;

    exports io.pickleflow.reporting.console;

    provides ReporterFactory with ConsoleReporterFactory;
}
