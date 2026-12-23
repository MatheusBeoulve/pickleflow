import io.pickleflow.platform.api.ExecutableSpecification;

/**
 * TestNG runner for PickleFlow {@link ExecutableSpecification}s.
 */
module io.pickleflow.runner.testng {
    requires transitive io.pickleflow.runner.core;
    requires transitive org.testng;

    exports io.pickleflow.runner.testng;

    uses ExecutableSpecification;
}
