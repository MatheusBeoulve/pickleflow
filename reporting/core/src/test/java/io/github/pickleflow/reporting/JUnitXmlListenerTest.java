package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.PlanSource;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JUnitXmlListenerTest {

    @ParameterizedTest(name = "{0} ns is {1} s")
    @CsvSource({
        "0,             0.000",
        "499999,        0.000",
        "500000,        0.001",
        "7000000,       0.007",
        "14000000,      0.014",
        "1234000000,    1.234",
        "59999500000,   60.000",
        "3600000000000, 3600.000"})
    void writesSecondsToTheMillisecondTheSameOnEveryHost(long nanos, String seconds) {
        assertThat(JUnitXmlListener.seconds(Duration.ofNanos(nanos))).isEqualTo(seconds);
    }

    @Test
    void writesDurationsLongerThanNanosecondsCountInALong() {
        assertThat(JUnitXmlListener.seconds(Duration.ofMillis(Long.MAX_VALUE))).isEqualTo("9223372036854775.807");
        assertThat(JUnitXmlListener.seconds(Duration.ofDays(200 * 365))).isEqualTo("6307200000.000");
        assertThat(JUnitXmlListener.seconds(Duration.ofSeconds(Long.MAX_VALUE, 999_999_999)))
                .isEqualTo("9223372036854775808.000");
    }

    @Test
    void refusesANegativeDurationAsNoOutcomeHasOne() {
        assertThatThrownBy(() -> JUnitXmlListener.seconds(Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void writesTimestampFileAndFeatureSystemOutAsWellFormedXml() throws Exception {
        PlanNode scenario = new PlanNode("features/cart.feature:4", Kind.SCENARIO, "Paying", true,
                "", "features/cart.feature", 4, 3, List.of(), List.of(), List.of(), List.of(), PlanSource.NONE, null);
        PlanNode feature = new PlanNode("features/cart.feature:1", Kind.FEATURE, "Cart", false,
                "", "features/cart.feature", 1, 1, List.of(), List.of(), List.of(),
                List.of(scenario), PlanSource.NONE, null);
        PlanNode root = run(List.of(feature));
        Instant startedAt = Instant.parse("2026-12-27T12:00:00Z");

        StringBuilder out = new StringBuilder();
        try (JUnitXmlListener listener = new JUnitXmlListener(out)) {
            listener.on(new Plan("pickleflow", root, startedAt));
            listener.on(new Published(feature.id(), Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("feature setup\u0000ok")), startedAt));
            listener.on(new Published(scenario.id(), Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("scenario log")), startedAt));
            listener.on(new NodeCompleted(scenario.id(),
                    new Outcome(Status.PASSED, Duration.ofMillis(10), null), startedAt));
            listener.on(new NodeCompleted(feature.id(),
                    new Outcome(Status.PASSED, Duration.ofMillis(15), null), startedAt));
            listener.on(new NodeCompleted(root.id(),
                    new Outcome(Status.PASSED, Duration.ofMillis(20), null), startedAt));
        }

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        Document doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(out.toString())));
        Element suite = (Element) doc.getElementsByTagName("testsuite").item(0);
        Element testCase = (Element) doc.getElementsByTagName("testcase").item(0);

        assertThat(suite.getAttribute("timestamp")).isEqualTo("2026-12-27T12:00:00Z");
        assertThat(testCase.getAttribute("file")).isEqualTo("features/cart.feature");
        assertThat(out.toString()).contains("feature setupok").contains("scenario log");
    }
}
