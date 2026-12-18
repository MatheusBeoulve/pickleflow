import io.pickleflow.platform.api.ExecutableSpecification;

/**
 * Runs Extended Gherkin specifications: the launcher reading the features of the
 * {@link ExecutableSpecification}s when a run starts and building their execution tree from their glue, the default
 * {@link io.pickleflow.platform.api.Engine} of the platform API, and the {@link io.pickleflow.platform.api.Resolver}s it
 * adds to lifetimes.
 */
@SuppressWarnings("module") // the processor, which the binding package is exported to, depends on the runtime
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.api;
    requires transitive io.pickleflow.config.api;
    requires io.pickleflow.gherkin;
    // the dialects on the class path; generated tag definitions bind tags with its TagBinder
    requires transitive io.pickleflow.gherkin.jvm;

    exports io.pickleflow.runtime;
    // internal: how features bind to glue, shared with the processor so it checks features as a run binds them, and
    // with the JUnit engine so package / package-name selectors and filters use the same feature-to-package mapping
    exports io.pickleflow.runtime.binding to io.pickleflow.processor, io.pickleflow.runner.junit5;

    uses ExecutableSpecification;
}
