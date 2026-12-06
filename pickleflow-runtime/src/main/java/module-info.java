/**
 * Runs execution trees: the default {@link io.pickleflow.platform.api.Engine} of the platform API, and the
 * {@link io.pickleflow.platform.api.Resolver}s it adds to lifetimes.
 */
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.api;

    exports io.pickleflow.runtime;
}
