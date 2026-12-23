/**
 * The Gherkin dialects a class path carries as data, for any tool running on the JVM.
 */
module io.pickleflow.gherkin.classpath {
    requires transitive org.jspecify;
    requires transitive io.pickleflow.gherkin.model;
    requires jakarta.json;

    exports io.pickleflow.gherkin.classpath;
}
