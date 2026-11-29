/**
 * JUnit Platform {@link org.junit.platform.engine.TestEngine} for PickleFlow specifications.
 */
module io.pickleflow.junit.jupiter {
    requires static io.avaje.spi;
    requires transitive io.pickleflow.platform;
    requires transitive org.junit.platform.engine;
    requires transitive org.jspecify;

    exports io.pickleflow.junit.jupiter;

    provides org.junit.platform.engine.TestEngine
            with io.pickleflow.junit.jupiter.PickleFlowTestEngine;
}
