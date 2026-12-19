/**
 * Compile-time contract for building a PickleFlow processor: tag behavior annotations and processor extension points.
 * The glue annotations live in {@code io.pickleflow.glue.annotation.api}; tag policies are
 * {@link io.pickleflow.platform.api.Middleware}s of the execution tree.
 */
module io.pickleflow.processor.api {
    requires transitive java.compiler;
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.interchange;
    requires transitive org.jspecify;

    exports io.pickleflow.processor.api;
}
