/**
 * What the Gherkin libraries need only on a JVM: tag types read from annotation classes or class files, tags bound to
 * annotation instances, typed tag queries, and the vocabulary found on a class path.
 */
module io.pickleflow.gherkin.jvm {
    requires transitive io.pickleflow.gherkin.api;
    requires io.pickleflow.reflect;
    requires io.github.classgraph;

    exports io.pickleflow.gherkin.jvm;
}
