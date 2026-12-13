package io.pickleflow.reporting.junitxml;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.reporting.api.ReporterFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class JUnitXmlReporterTest {

    @Test
    void writesValidJUnitXmlSuitesAndCases(@TempDir Path tempDir) throws Exception {
        JUnitXmlReporter reporter = new JUnitXmlReporter(tempDir);

        Leaf passed = scenario("s1", "Valid payment");
        Leaf failed = scenario("s2", "Expired card");
        Leaf pending = scenario("s3", "Crypto checkout");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Checkout"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(passed, failed, pending));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature));

        Instant now = Instant.now();
        reporter.on(new Completed(passed, 1, new Result(Status.PASSED, null, Duration.ofMillis(15)), now));
        reporter.on(new Completed(failed, 1,
                new Result(Status.FAILED, new AssertionError("bad status"), Duration.ofMillis(20)), now));
        reporter.on(new Completed(pending, 1,
                new Result(Status.PENDING, new PendingException("not built"), Duration.ofMillis(1)), now));
        reporter.on(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature failed"), Duration.ofMillis(36)), now));
        reporter.on(new Completed(run, 1,
                new Result(Status.FAILED, new AssertionError("run failed"), Duration.ofMillis(40)), now));

        Path report = tempDir.resolve("TEST-pickleflow.xml");
        assertThat(Files.exists(report)).isTrue();

        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile());
        Element suite = (Element) doc.getElementsByTagName("testsuite").item(0);
        assertThat(suite.getAttribute("name")).isEqualTo("Checkout");
        assertThat(suite.getAttribute("tests")).isEqualTo("3");
        assertThat(suite.getAttribute("failures")).isEqualTo("1");
        assertThat(suite.getAttribute("skipped")).isEqualTo("1");

        NodeList cases = suite.getElementsByTagName("testcase");
        assertThat(cases.getLength()).isEqualTo(3);
        Element failedCase = (Element) cases.item(1);
        assertThat(failedCase.getAttribute("name")).isEqualTo("Expired card");
        assertThat(failedCase.getElementsByTagName("failure").item(0).getAttributes()
                .getNamedItem("message").getTextContent()).isEqualTo("bad status");
    }

    @Test
    void factoryHonorsConfigurationFlags(@TempDir Path tempDir) {
        ReporterFactory factory = ServiceLoader.load(ReporterFactory.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(candidate -> candidate.id().equals("junit-xml"))
                .findFirst()
                .orElseThrow();

        assertThat(factory.create(config(Map.of()))).isEmpty();
        assertThat(factory.create(config(Map.of(JUnitXmlReporterFactory.ENABLED_KEY, true)))).isPresent();
        assertThat(factory.create(config(Map.of(JUnitXmlReporterFactory.OUTPUT_DIR_KEY, tempDir.toString()))))
                .isPresent();
        assertThat(factory.create(config(Map.of(
                JUnitXmlReporterFactory.ENABLED_KEY, false,
                JUnitXmlReporterFactory.OUTPUT_DIR_KEY, tempDir.toString()
        )))).isEmpty();
    }

    @Test
    void sanitizesInvalidXmlCharactersIncludingNonCharactersAndUnpairedSurrogates(@TempDir Path tempDir)
            throws Exception {
        JUnitXmlReporter reporter = new JUnitXmlReporter(tempDir);
        String dirtyMessage = "bad\u0000msg\uFFFEend\uFFFFmid\uD800pair\uD83D\uDE00ok";
        Leaf failed = scenario("s1", "Dirty\uFFFFName");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Dirty\u0007Suite"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(failed));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant now = Instant.now();
        reporter.on(new Completed(failed, 1,
                new Result(Status.FAILED, new AssertionError(dirtyMessage), Duration.ofMillis(5)), now));
        reporter.on(new Completed(feature, 1, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
        reporter.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(7)), now));

        Path report = tempDir.resolve("TEST-pickleflow.xml");
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile());
        Element suite = (Element) doc.getElementsByTagName("testsuite").item(0);
        assertThat(suite.getAttribute("name")).isEqualTo("DirtySuite");
        Element failedCase = (Element) suite.getElementsByTagName("testcase").item(0);
        assertThat(failedCase.getAttribute("name")).isEqualTo("DirtyName");
        assertThat(failedCase.getElementsByTagName("failure").item(0).getAttributes()
                .getNamedItem("message").getTextContent())
                .isEqualTo("badmsgendmidpair\uD83D\uDE00ok");
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> {});
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }

    private static Configuration config(Map<String, Object> values) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.ofNullable(values.get(key)).map(clazz::cast);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
    }
}
