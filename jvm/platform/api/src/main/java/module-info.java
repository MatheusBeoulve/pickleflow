/**
 * The execution tree of Extended Gherkin specifications and the contract of the engine that runs it: nodes mirroring
 * the feature files, their order, concurrency, middleware, constraints and lifetimes, the run's events, and the
 * annotations giving {@code @Meta} tags their behavior.
 */
module io.github.pickleflow.platform.api {
    requires transitive io.github.pickleflow.gherkin.model;
    requires transitive io.github.pickleflow.injection.api;
    requires transitive org.jspecify;

    exports io.github.pickleflow.platform.api;
}
