/**
 * Compile-time contract for building a PickleFlow indexer: tag behavior annotations and feature extension points.
 * The glue annotations live in {@code io.pickleflow.glue.annotation.api}; tag policies are
 * {@link io.pickleflow.platform.api.Middleware}s of the execution tree.
 */
module io.pickleflow.indexer.api {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.gherkin.annotation.api;
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.interchange;
    requires transitive org.jspecify;

    exports io.pickleflow.indexer.api;
}
