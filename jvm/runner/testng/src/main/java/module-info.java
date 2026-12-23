import io.github.pickleflow.platform.api.ExecutableSpecification;

/**
 * TestNG runner for PickleFlow {@link ExecutableSpecification}s.
 */
module io.github.pickleflow.runner.testng {
    requires transitive io.github.pickleflow.runner.core;
    requires transitive org.testng;

    exports io.github.pickleflow.runner.testng;

    uses ExecutableSpecification;
}
