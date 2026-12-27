import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.runner.junit5.AbortedFailures;
import io.github.pickleflow.runner.junit5.PickleFlowTestEngine;
import org.junit.platform.engine.TestEngine;

/**
 * JUnit 5 (JUnit Platform) {@link TestEngine} for PickleFlow.
 */
@SuppressWarnings("module") // junit5 intentionally encodes JUnit major version 5
module io.github.pickleflow.runner.junit5 {
    requires transitive io.github.pickleflow.runner;
    requires transitive org.junit.platform.engine;
    requires io.github.pickleflow.glue.rules;
    requires static io.avaje.spi;

    exports io.github.pickleflow.runner.junit5;

    uses ExecutableSpecification;
    provides TestEngine with PickleFlowTestEngine;
    provides FailureClassifier with AbortedFailures;
}
