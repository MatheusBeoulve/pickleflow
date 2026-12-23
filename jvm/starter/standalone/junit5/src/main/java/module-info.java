/**
 * Standalone closed-box PickleFlow starter wiring SmallRye Config, Guice 7, the JUnit 5 runner, and reporters.
 */
module io.pickleflow.starter.standalone {
    requires transitive io.pickleflow.starter.standalone.core;
    requires transitive io.pickleflow.runner.junit5;
}
