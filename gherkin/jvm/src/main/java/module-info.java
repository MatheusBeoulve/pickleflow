/**
 * What the Gherkin libraries need only on a JVM: tag types read from annotation classes, class files or compiler
 * elements, tags bound to
 * annotation instances, typed tag queries, and the vocabulary found on a class path.
 */
module io.pickleflow.gherkin.jvm {
    requires transitive io.pickleflow.gherkin.api;
    requires transitive io.pickleflow.annotation.api;
    requires io.github.classgraph;
    requires jakarta.json;
    // only ElementTagTypes reads compiler elements, and only an annotation processor, where they are, uses it
    requires static transitive java.compiler;

    exports io.pickleflow.gherkin.jvm;
}
