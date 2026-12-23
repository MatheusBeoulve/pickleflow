/**
 * Standalone TestNG PickleFlow starter wiring SmallRye Config, Guice 7, the TestNG runner, and reporters.
 */
module io.github.pickleflow.starter.standalone.testng {
    requires transitive io.github.pickleflow.starter.standalone.core;
    requires transitive io.github.pickleflow.runner.testng;
}
