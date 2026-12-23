/**
 * Extended Gherkin for glue written on the JVM: {@code @Meta} tag types read from annotation classes, class files or
 * compiler elements, tags bound to annotation instances, typed tag queries, and the vocabulary found on a class path.
 */
module io.github.pickleflow.gherkin.jvm {
    requires transitive io.github.pickleflow.gherkin.api;
    requires transitive io.github.pickleflow.annotation.api;
    requires transitive io.github.pickleflow.gherkin.annotation.api;
    requires io.github.classgraph;
    // only ElementTagTypes reads compiler elements, and only an annotation processor, where they are, uses it
    requires static transitive java.compiler;

    exports io.github.pickleflow.gherkin.jvm;
}
