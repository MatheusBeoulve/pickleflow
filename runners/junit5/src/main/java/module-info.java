import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.runner.junit5.PickleFlowTestEngine;
import org.junit.platform.engine.TestEngine;

/**
 * JUnit 5 (JUnit Platform) {@link TestEngine} for PickleFlow.
 */
@SuppressWarnings("module") // junit5 intentionally encodes JUnit major version 5
module io.pickleflow.runner.junit5 {
    requires transitive io.pickleflow.runner.core;
    requires transitive org.junit.platform.engine;
    requires io.pickleflow.glue.rules;
    requires static io.avaje.spi;

    exports io.pickleflow.runner.junit5;

    uses ExecutableSpecification;
    provides TestEngine with PickleFlowTestEngine;
}
