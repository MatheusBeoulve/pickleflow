package io.github.pickleflow.it.conformance;

import io.github.pickleflow.runner.NodeTargetSelector;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.testng.TestNG;
import org.testng.xml.XmlClass;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Runs each run case of the conformance kit through the TestNG runner, as a suite would: a class extending the
 * runner's base class, the case's settings and its feature files as {@code pickleflow.select} in the suite's
 * parameters.
 */
class TestNGRunnerConformanceTest {

    @TempDir
    Path dir;

    @TestFactory
    Stream<DynamicTest> everyCaseRunsAsItExpects() {
        return RunnerCases.each(dir, (settings, files) -> {
            Map<String, String> parameters = new LinkedHashMap<>(settings);
            parameters.put(NodeTargetSelector.SELECT_KEY, String.join(",", files));
            XmlSuite suite = new XmlSuite();
            suite.setName("conformance");
            XmlTest test = new XmlTest(suite);
            test.setName("case");
            test.setParameters(parameters);
            test.setXmlClasses(List.of(new XmlClass(ConformanceSuite.class)));
            TestNG testng = new TestNG(false);
            testng.setXmlSuites(List.of(suite));
            testng.setUseDefaultListeners(false);
            testng.setVerbose(0);
            testng.run();
            return !testng.hasFailure();
        });
    }
}
