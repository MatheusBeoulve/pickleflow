/**
 * The annotations users put in their code to write PickleFlow glue.
 */
module io.pickleflow.glue.annotation.api {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.annotation.api;
    requires transitive io.pickleflow.gherkin.annotation.api;

    exports io.pickleflow.glue.annotation.api;
}
