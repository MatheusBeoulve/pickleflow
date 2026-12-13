import io.pickleflow.reporting.api.Reporter;
import io.pickleflow.reporting.api.ReportingObserverProvider;
import io.pickleflow.runner.core.ObserverProvider;

/**
 * Reporting SPI, composable event-session utilities, and runner bridge for PickleFlow.
 */
module io.pickleflow.reporting.api {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.config.api;
    requires transitive io.pickleflow.runner.core;
    requires static io.avaje.spi;

    exports io.pickleflow.reporting.api;

    uses Reporter;
    provides ObserverProvider with ReportingObserverProvider;
}
