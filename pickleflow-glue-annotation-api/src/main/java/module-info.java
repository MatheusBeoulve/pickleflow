/**
 * The annotations users put in their code to write PickleFlow glue.
 */
module io.pickleflow.glue.annotation.api {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.annotation.api;
    requires transitive io.pickleflow.injection.api;
    requires transitive org.jspecify;

    exports io.pickleflow.glue.annotation.api;
}
