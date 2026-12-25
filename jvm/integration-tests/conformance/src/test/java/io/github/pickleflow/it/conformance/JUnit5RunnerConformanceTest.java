package io.github.pickleflow.it.conformance;

import io.github.pickleflow.runner.junit5.PickleFlowTestEngine;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.testkit.engine.EngineTestKit;

import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * Runs each run case of the conformance kit through the JUnit Platform engine, as a build would: the case's feature
 * files selected as class path resources, its settings as configuration parameters.
 */
class JUnit5RunnerConformanceTest {

    @TempDir
    Path dir;

    @TestFactory
    Stream<DynamicTest> everyCaseRunsAsItExpects() {
        return RunnerCases.each(dir, (settings, files) -> EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                .selectors(files.stream().map(DiscoverySelectors::selectClasspathResource)
                        .toArray(DiscoverySelector[]::new))
                .configurationParameters(settings)
                .execute()
                .allEvents().failed().count() == 0);
    }
}
