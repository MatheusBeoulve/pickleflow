import io.pickleflow.platform.api.ExecutableSpecification;

/**
 * Runs execution trees: the default {@link io.pickleflow.platform.api.Engine} of the platform API, the
 * {@link io.pickleflow.platform.api.Resolver}s it adds to lifetimes, and the launcher assembling a run.
 */
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.api;

    exports io.pickleflow.runtime;

    uses ExecutableSpecification;
}
