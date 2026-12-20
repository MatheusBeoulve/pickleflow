import io.pickleflow.reporting.api.Reporter;
import io.pickleflow.reporting.events.EventsReporter;

/**
 * Streaming NDJSON event reporter for PickleFlow runs.
 */
module io.pickleflow.reporting.events {
    requires transitive io.pickleflow.reporting.api;
    requires io.pickleflow.interchange;
    requires static io.avaje.spi;

    exports io.pickleflow.reporting.events;

    provides Reporter with EventsReporter;
}
