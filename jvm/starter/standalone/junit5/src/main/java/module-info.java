/**
 * Standalone closed-box PickleFlow starter wiring SmallRye Config, Guice 7, the JUnit 5 runner, and reporters.
 *
 * <p>Named after JUnit Jupiter rather than its artifact's {@code junit5}: a module name ending in digits draws a
 * javac warning unless the module holds a package of that name, and this one holds none.</p>
 */
module io.github.pickleflow.starter.standalone.jupiter {
    requires transitive io.github.pickleflow.starter.standalone;
    requires transitive io.github.pickleflow.runner.junit5;
}
