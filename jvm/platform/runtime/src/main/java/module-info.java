import io.github.pickleflow.platform.api.ExecutableSpecification;

/**
 * Runs Extended Gherkin specifications: the launcher reading the features of the
 * {@link ExecutableSpecification}s when a run starts and building their execution tree from their glue, and the default
 * {@link io.github.pickleflow.platform.api.Engine} of the platform API.
 */
module io.github.pickleflow.platform.runtime {
    requires transitive io.github.pickleflow.platform.api;
    requires transitive io.github.pickleflow.gherkin.api;
    requires io.github.pickleflow.gherkin;
    requires io.github.pickleflow.glue.model.api;
    requires io.github.pickleflow.glue.rules;
    // builds the execution tree of the features it reads, as the indexer checks them
    requires io.github.pickleflow.platform.tree;
    // the dialects on the class path; generated tag definitions bind tags with its TagBinder
    requires transitive io.github.pickleflow.gherkin.tags;
    requires io.github.pickleflow.gherkin.dialect.classpath;

    exports io.github.pickleflow.platform.runtime;

    uses ExecutableSpecification;
}
