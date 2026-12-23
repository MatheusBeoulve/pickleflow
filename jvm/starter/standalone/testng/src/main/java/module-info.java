/**
 * Standalone TestNG PickleFlow starter wiring SmallRye Config, Guice 7, the TestNG runner, and reporters.
 */
module io.pickleflow.starter.standalone.testng {
    requires transitive io.pickleflow.starter.standalone.core;
    requires transitive io.pickleflow.runner.testng;
}
