/**
 * Compile-time contract for building a PickleFlow indexer: tag behavior annotations and the feature source extension point.
 * The glue annotations live in {@code io.github.pickleflow.glue.annotation.api}; tag policies are
 * {@link io.github.pickleflow.platform.api.Middleware}s of the execution tree.
 */
module io.github.pickleflow.indexer.api {
    requires transitive io.github.pickleflow.gherkin.model;
    requires transitive io.github.pickleflow.gherkin.annotation.api;
    requires transitive io.github.pickleflow.platform.api;
    requires transitive io.github.pickleflow.interchange;
    requires transitive org.jspecify;

    exports io.github.pickleflow.indexer.api;
}
