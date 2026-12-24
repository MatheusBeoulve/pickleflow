/**
 * The annotations users put in their code to write PickleFlow glue and give their tags behavior.
 */
module io.github.pickleflow.glue.annotation.api {
    requires transitive io.github.pickleflow.gherkin.model;
    requires transitive io.github.pickleflow.annotation.api;
    requires transitive io.github.pickleflow.gherkin.annotation.api;
    requires transitive io.github.pickleflow.platform.api;

    exports io.github.pickleflow.glue.annotation.api;
}
