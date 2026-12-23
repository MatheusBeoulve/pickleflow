import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.events.EventsReporter;

/**
 * Streaming NDJSON event reporter for PickleFlow runs.
 */
module io.github.pickleflow.reporting.events {
    requires transitive io.github.pickleflow.reporting.api;
    requires io.github.pickleflow.interchange;
    requires static io.avaje.spi;

    exports io.github.pickleflow.reporting.events;

    provides Reporter with EventsReporter;
}
