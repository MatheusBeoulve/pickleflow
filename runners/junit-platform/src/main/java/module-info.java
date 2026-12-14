import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.runner.junit.PickleFlowTestEngine;
import org.junit.platform.engine.TestEngine;

/**
 * JUnit Platform {@link TestEngine} for PickleFlow.
 */
module io.pickleflow.runner.junit {
    requires transitive io.pickleflow.runner.core;
    requires transitive org.junit.platform.engine;
    requires static io.avaje.spi;

    exports io.pickleflow.runner.junit;

    uses ExecutableSpecification;
    provides TestEngine with PickleFlowTestEngine;
}
