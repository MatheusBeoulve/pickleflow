/**
 * The contract every reader of JVM glue binds to, whatever it reads code from: the glue model it yields, the
 * {@link io.pickleflow.glue.model.api.GlueBackend backend} a host reads classes, methods and annotations through, the
 * {@link io.pickleflow.glue.model.api.GlueDialect dialect} SPI translating other frameworks' glue, and the
 * {@link io.pickleflow.glue.model.api.JvmProblem problem codes}. The rules themselves live in one implementation,
 * {@code pickleflow-glue-rules}.
 */
module io.pickleflow.glue.model.api {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.annotation.api;
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.interchange;
    requires transitive org.jspecify;

    exports io.pickleflow.glue.model.api;
}
