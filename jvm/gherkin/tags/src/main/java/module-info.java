/**
 * Extended Gherkin for glue written on the JVM: {@code @Meta} tag types read from annotation classes or class files,
 * tags bound to annotation instances, typed tag queries, and the vocabulary found on a class path.
 */
module io.github.pickleflow.gherkin.tags {
    requires transitive io.github.pickleflow.gherkin.api;
    requires transitive io.github.pickleflow.annotation.api;
    requires transitive io.github.pickleflow.gherkin.annotation.api;
    requires io.github.classgraph;

    exports io.github.pickleflow.gherkin.tags;
}
