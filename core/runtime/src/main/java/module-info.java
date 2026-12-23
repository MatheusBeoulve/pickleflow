import io.pickleflow.platform.api.ExecutableSpecification;

/**
 * Runs Extended Gherkin specifications: the launcher reading the features of the
 * {@link ExecutableSpecification}s when a run starts and building their execution tree from their glue, and the default
 * {@link io.pickleflow.platform.api.Engine} of the platform API.
 */
@SuppressWarnings("module") // the indexer, which the binding package is exported to, depends on the runtime
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.api;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.glue.model.api;
    requires io.pickleflow.glue.rules;
    // the dialects on the class path; generated tag definitions bind tags with its TagBinder
    requires transitive io.pickleflow.gherkin.jvm;
    requires io.pickleflow.gherkin.classpath;

    exports io.pickleflow.runtime;
    // internal: how features bind to glue, shared with the indexer so it checks features as a run binds them, and
    // with the JUnit engine so package / package-name selectors and filters use the same feature-to-package mapping
    exports io.pickleflow.runtime.binding to io.pickleflow.indexer;

    uses ExecutableSpecification;
}
