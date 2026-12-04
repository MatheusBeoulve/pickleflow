/**
 * The execution tree of Extended Gherkin specifications and the contract of the engine that runs it: nodes mirroring
 * the feature files, their order, concurrency, middleware, constraints and lifetimes, and the run's events.
 */
module io.pickleflow.platform.api {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.injection.api;
    requires transitive org.jspecify;

    exports io.pickleflow.platform.api;
}
