import io.pickleflow.platform.api.ExecutableSpecification;

/**
 * Runs Extended Gherkin specifications: the launcher reading the features of the
 * {@link ExecutableSpecification}s when a run starts and building their execution tree from their glue, the default
 * {@link io.pickleflow.platform.api.Engine} of the platform API, and the {@link io.pickleflow.platform.api.Resolver}s it
 * adds to lifetimes.
 */
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.api;
    requires io.pickleflow.gherkin;
    // the dialects on the class path; generated tag definitions bind tags with its TagBinder
    requires transitive io.pickleflow.gherkin.jvm;

    exports io.pickleflow.runtime;

    uses ExecutableSpecification;
}
