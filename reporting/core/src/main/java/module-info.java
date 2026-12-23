import io.github.pickleflow.reporting.api.Reporter;

/**
 * What PickleFlow's reporters share: a run's tree and snapshot from its events, and which reporters a run writes.
 */
module io.github.pickleflow.reporting {
    requires transitive io.github.pickleflow.reporting.api;

    uses Reporter;

    exports io.github.pickleflow.reporting;
}
