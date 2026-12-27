import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.runner.testng.SkipFailures;

/**
 * TestNG runner for PickleFlow {@link ExecutableSpecification}s.
 */
module io.github.pickleflow.runner.testng {
    requires transitive io.github.pickleflow.runner;
    requires transitive org.testng;

    exports io.github.pickleflow.runner.testng;

    uses ExecutableSpecification;
    provides FailureClassifier with SkipFailures;
}
