package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.assertj.core.api.Assertions.assertThat;

class JUnitXmlListenerTest {

    @Test
    void writesValidJUnitXmlSuitesAndCasesOnSessionClose(@TempDir Path tempDir) throws Exception {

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
        try (Sessions.Report session = Sessions.junitXml(tempDir.resolve("TEST-pickleflow.xml"))) {
            session.on(new Published(passed, Published.ATTACHMENT, Map.of("name", new Value.Text("receipt")),
                    new Content("image/png", new Content.Binary(new byte[] {1, 2, 3})), now));
            session.on(new Published(passed, "com.acme.unknown", Map.of(), null, now));
            session.on(new Completed(passed, new Result(Status.PASSED, null, Duration.ofMillis(15)), now));
            session.on(new Published(failed, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("card <declined>")), now));
            session.on(new Completed(failed,
                    new Result(Status.FAILED, new AssertionError("bad status"), Duration.ofMillis(20)), now));
            session.on(new Completed(pending,
                    new Result(Status.PENDING, new PendingException("not built"), Duration.ofMillis(1)), now));
            session.on(new Completed(feature,
                    new Result(Status.FAILED, new AssertionError("feature failed"), Duration.ofMillis(36)), now));
            session.on(new Completed(run,
                    new Result(Status.FAILED, new AssertionError("run failed"), Duration.ofMillis(40)), now));
        }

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
        assertThat(failedCase.getElementsByTagName("system-out").item(0).getTextContent())
                .isEqualTo("card <declined>\n");
        assertThat(((Element) cases.item(0)).getElementsByTagName("system-out").item(0).getTextContent())
                .as("bytes by their name, media type and size; a type reports do not know skipped")
                .isEqualTo("[attachment receipt (image/png, 3 bytes)]\n");
        assertThat(((Element) cases.item(2)).getElementsByTagName("system-out").getLength()).isZero();
    }

    @Test
    void sanitizesInvalidXmlCharactersIncludingNonCharactersAndUnpairedSurrogates(@TempDir Path tempDir)
            throws Exception {
        String dirtyMessage = "bad\u0000msg\uFFFEend\uFFFFmid\uD800pair\uD83D\uDE00ok\n<&\"line\">\ttwo";
        Leaf failed = scenario("s1", "Dirty\uFFFFName");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Dirty\u0007Suite"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(failed));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.junitXml(tempDir.resolve("TEST-pickleflow.xml"))) {
            session.on(new Completed(failed,
                    new Result(Status.FAILED, new AssertionError(dirtyMessage), Duration.ofMillis(5)), now));
            session.on(new Completed(feature, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
            session.on(new Completed(run, new Result(Status.PASSED, null, Duration.ofMillis(7)), now));
        }

        Path report = tempDir.resolve("TEST-pickleflow.xml");
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile());
        Element suite = (Element) doc.getElementsByTagName("testsuite").item(0);
        assertThat(suite.getAttribute("name")).isEqualTo("DirtySuite");
        Element failedCase = (Element) suite.getElementsByTagName("testcase").item(0);
        assertThat(failedCase.getAttribute("name")).isEqualTo("DirtyName");
        assertThat(failedCase.getElementsByTagName("failure").item(0).getAttributes()
                .getNamedItem("message").getTextContent())
                .isEqualTo("badmsgendmidpair\uD83D\uDE00ok\n<&\"line\">\ttwo");
    }

    @Test
    void writesSkippedCasesBrokenFeatureLeavesAndNullFailureMessages(@TempDir Path tempDir)
            throws Exception {
        Leaf skipped = scenario("s1", "Skipped scenario");
        Leaf nullMsgFailure = scenario("s2", "Null message failure");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Mixed"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(skipped, nullMsgFailure));
        Leaf brokenFeature = new Leaf(
                descriptor("broken.feature", Descriptor.Kind.FEATURE, "Broken"),
                List.of(), List.of(), List.of(), l -> { });
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature, brokenFeature));

        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.junitXml(tempDir.resolve("TEST-pickleflow.xml"))) {
            session.on(new Completed(skipped, new Result(Status.SKIPPED, null, Duration.ZERO), now));
            session.on(new Completed(nullMsgFailure,
                    new Result(Status.FAILED, new AssertionError(), Duration.ofMillis(3)), now));
            session.on(new Completed(feature, new Result(Status.PASSED, null, Duration.ofMillis(4)), now));
            session.on(new Completed(brokenFeature,
                    new Result(Status.FAILED, new IllegalStateException("broken-leaf"), Duration.ofMillis(2)), now));
            session.on(new Completed(run, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
        }

        Path report = tempDir.resolve("TEST-pickleflow.xml");
        assertThat(Files.isRegularFile(report)).isTrue();
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile());
        assertThat(doc.getElementsByTagName("testsuite").getLength()).isEqualTo(2);
        assertThat(Files.readString(report))
                .contains("<skipped")
                .contains("Broken")
                .contains("broken-leaf");
    }

    @Test
    void reportsFeatureLevelFailureEvenWhenAllScenariosPassed(@TempDir Path tempDir) throws Exception {
        Leaf passed = scenario("s1", "Passed scenario");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Failing feature hook"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(passed));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.junitXml(tempDir.resolve("TEST-pickleflow.xml"))) {
            session.on(new Completed(passed, new Result(Status.PASSED, null, Duration.ofMillis(5)), now));
            session.on(new Completed(feature,
                    new Result(Status.FAILED, new AssertionError("feature hook failed"), Duration.ofMillis(7)), now));
            session.on(new Completed(run,
                    new Result(Status.FAILED, new AssertionError("run cleanup failed"), Duration.ofMillis(8)), now));
        }

        String xml = Files.readString(tempDir.resolve("TEST-pickleflow.xml"));
        assertThat(xml).contains("feature hook failed");
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(tempDir.resolve("TEST-pickleflow.xml").toFile());
        Element suite = (Element) doc.getElementsByTagName("testsuite").item(0);
        assertThat(suite.getAttribute("failures")).isEqualTo("1");
        assertThat(suite.getAttribute("tests")).isEqualTo("2");
    }

    @Test
    void reportsRunLevelFailureWhenNoFeatureFailed(@TempDir Path tempDir) throws Exception {
        Leaf passed = scenario("s1", "Passed scenario");
        Container feature = new Container(
                descriptor("f1", Descriptor.Kind.FEATURE, "Passing feature"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(passed));
        Container run = new Container(
                descriptor("run", Descriptor.Kind.RUN, "PickleFlow"),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        Instant now = Instant.now();
        try (Sessions.Report session = Sessions.junitXml(tempDir.resolve("TEST-pickleflow.xml"))) {
            session.on(new Completed(passed, new Result(Status.PASSED, null, Duration.ofMillis(5)), now));
            session.on(new Completed(feature, new Result(Status.PASSED, null, Duration.ofMillis(7)), now));
            session.on(new Completed(run,
                    new Result(Status.FAILED, new AssertionError("run cleanup failed"), Duration.ofMillis(8)), now));
        }

        String xml = Files.readString(tempDir.resolve("TEST-pickleflow.xml"));
        assertThat(xml).contains("run cleanup failed");
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(tempDir.resolve("TEST-pickleflow.xml").toFile());
        NodeList suites = doc.getElementsByTagName("testsuite");
        assertThat(suites.getLength()).isEqualTo(2);
        Element runSuite = (Element) suites.item(1);
        assertThat(runSuite.getAttribute("name")).isEqualTo("PickleFlow");
        assertThat(runSuite.getAttribute("failures")).isEqualTo("1");
    }

    private static Leaf scenario(String id, String name) {
        return new Leaf(descriptor(id, Descriptor.Kind.SCENARIO, name), List.of(), List.of(), List.of(), l -> { });
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name) {
        return new Descriptor(id, kind, name, null, null, Location.UNKNOWN, List.of());
    }
}
