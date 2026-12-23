/**
 * The annotations users put in their code to write PickleFlow glue.
 */
module io.github.pickleflow.glue.annotation.api {
    requires transitive io.github.pickleflow.gherkin.model;
    requires transitive io.github.pickleflow.annotation.api;
    requires transitive io.github.pickleflow.gherkin.annotation.api;

    exports io.github.pickleflow.glue.annotation.api;
}
