/**
 * The Gherkin dialects a class path carries as data, for any tool running on the JVM.
 */
module io.github.pickleflow.gherkin.dialect.classpath {
    requires transitive org.jspecify;
    requires transitive io.github.pickleflow.gherkin.model;
    requires jakarta.json;

    exports io.github.pickleflow.gherkin.dialect.classpath;
}
