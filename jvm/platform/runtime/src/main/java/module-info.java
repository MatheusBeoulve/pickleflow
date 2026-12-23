import io.pickleflow.platform.api.ExecutableSpecification;

/**
 * Runs Extended Gherkin specifications: the launcher reading the features of the
 * {@link ExecutableSpecification}s when a run starts and building their execution tree from their glue, and the default
 * {@link io.pickleflow.platform.api.Engine} of the platform API.
 */
module io.pickleflow.runtime {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.api;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.glue.model.api;
    requires io.pickleflow.glue.rules;
    // builds the execution tree of the features it reads, as the indexer checks them
    requires io.pickleflow.platform.tree;
    // the dialects on the class path; generated tag definitions bind tags with its TagBinder
    requires transitive io.pickleflow.gherkin.jvm;
    requires io.pickleflow.gherkin.classpath;

    exports io.pickleflow.runtime;

    uses ExecutableSpecification;
}
