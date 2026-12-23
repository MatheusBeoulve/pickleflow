/**
 * Standalone closed-box PickleFlow starter wiring SmallRye Config, Guice 7, the JUnit 5 runner, and reporters.
 */
module io.github.pickleflow.starter.standalone {
    requires transitive io.github.pickleflow.starter.standalone.core;
    requires transitive io.github.pickleflow.runner.junit5;
}
