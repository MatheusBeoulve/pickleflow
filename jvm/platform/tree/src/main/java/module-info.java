/**
 * Internal: builds the execution tree of Extended Gherkin features bound to their glue. Exported only to the runtime,
 * which runs the tree, and the indexer, which checks features with it at build time, so both report the same problems.
 */
@SuppressWarnings("module") // the modules it is exported to depend on this one: they are not visible when it compiles
module io.github.pickleflow.platform.tree {
    requires transitive io.github.pickleflow.platform.api;
    requires transitive io.github.pickleflow.gherkin.syntax;
    requires transitive io.github.pickleflow.glue.model.api;
    requires io.github.pickleflow.gherkin;
    requires io.github.pickleflow.glue.rules;

    exports io.github.pickleflow.platform.tree to io.github.pickleflow.platform.runtime, io.github.pickleflow.indexer;
}
