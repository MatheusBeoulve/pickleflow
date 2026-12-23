/**
 * Internal: builds the execution tree of Extended Gherkin features bound to their glue. Exported only to the runtime,
 * which runs the tree, and the indexer, which checks features with it at build time, so both report the same problems.
 */
@SuppressWarnings("module") // the modules it is exported to depend on this one: they are not visible when it compiles
module io.pickleflow.platform.tree {
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.gherkin.syntax;
    requires transitive io.pickleflow.glue.model.api;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.glue.rules;

    exports io.pickleflow.platform.tree to io.pickleflow.runtime, io.pickleflow.indexer;
}
