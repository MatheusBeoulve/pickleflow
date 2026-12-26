package io.github.pickleflow.platform.interchange;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.interchange.events.Content.Base64;
import io.github.pickleflow.interchange.results.RunResults;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** A run's results are written a line an event, in the published shape, as scenarios complete. */
class ResultsListenerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");

    @Test
    void aRunIsWrittenAsItGoesWithRetriesStepsAndWhatNeverRan(@TempDir Path dir) throws Exception {
        URI cart = dir.resolve("features/my cart.feature").toUri();
        Leaf pays = step("pays", "When the shopper pays", cart, 8);
        Leaf paid = step("paid", "Then it is paid", cart, 9);
        Container paying = new Container(new Descriptor("s1", Descriptor.Kind.SCENARIO, "Paying", "scenario", cart,
                new Location(7, 3), List.of(new Tag("@Retry", Map.of(), 6, 3))), 0, OnChildFailure.STOP,
                List.of(), List.of(), List.of(), List.of(pays, paid));
        Container never = new Container(new Descriptor("s2", Descriptor.Kind.SCENARIO, "Never", "scenario", cart,
                new Location(12, 3), List.of()), 0, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of());
        Container feature = new Container(new Descriptor("f1", Descriptor.Kind.FEATURE, "Cart", "feature", cart,
                new Location(1, 1), List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(paying, never));
        Leaf broken = new Leaf(new Descriptor("broken.feature", Descriptor.Kind.FEATURE, "broken.feature", null,
                dir.resolve("features/broken.feature").toUri(), Location.UNKNOWN, List.of()), List.of(), List.of(),
                List.of(), lifetime -> { });
        Container run = new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature, broken));

        Path file = dir.resolve("results.ndjson");
        AssertionError boom = new AssertionError("expected paid but was declined");
        try (Sessions.Report session = Sessions.results(file)) {
            session.on(new Started(run, NOW));
            session.on(new Started(paying, NOW));
            session.on(new Published(pays, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("paying 12.50")), NOW));
            session.on(new Finished(pays, passed(3), NOW));
            session.on(new Finished(paid, new Result(Status.FAILED, boom, Duration.ofMillis(4)), NOW));
            session.on(new Finished(paying, new Result(Status.FAILED, boom, Duration.ofMillis(7)), NOW));
            session.on(new Published(paying, "com.acme.retrying", Map.of("reason", new Value.Text("declined")),
                    null, NOW));
            assertThat(lines(file)).as("each line is out as soon as it is known").hasSize(1);
            session.on(new Started(paying, NOW));
            session.on(new Finished(pays, passed(2), NOW));
            session.on(new Finished(paid, passed(1), NOW));
            session.on(new Finished(paying, passed(3), NOW));
            session.on(new Published(paying, Published.ATTACHMENT, Map.of("name", new Value.Text("receipt")),
                    new Content("application/pdf", new Content.Binary(new byte[] {1, 2, 3})), NOW));
            session.on(new Completed(paying, passed(10), NOW));
            assertThat(lines(file)).hasSize(2);
            session.on(new Completed(feature, passed(10), NOW));
            session.on(new Completed(broken, new Result(Status.FAILED, new AssertionError("broken.feature "
                    + "cannot be read"), Duration.ZERO), NOW));
            session.on(new Completed(run, new Result(Status.FAILED, boom, Duration.ofMillis(12)), NOW));
        }

        List<String> lines = lines(file);
        Schema schema;
        try (InputStream in = Objects.requireNonNull(RunResults.class.getResourceAsStream(RunResults.SCHEMA))) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        }
        List<Object> parsed = new ArrayList<>();
        for (String line : lines) {
            assertThat(schema.validate(JSON.readTree(line))).as(line).isEmpty();
            parsed.add(JSON.readValue(line, Object.class));
        }
        RunResults.Reading reading = RunResults.read(parsed);
        assertThat(reading.problems()).isEmpty();
        assertThat(reading.producer()).isEqualTo("pickleflow-jvm");

        RunResults.Scenario first = reading.scenarios().getFirst();
        assertThat(first.name()).isEqualTo("Paying");
        assertThat(first.feature()).isEqualTo("Cart");
        assertThat(first.uri()).as("relative to the results file").isEqualTo("features/my%20cart.feature");
        assertThat(first.line()).isEqualTo(7);
        assertThat(first.tags()).containsExactly("@Retry");
        assertThat(first.status()).isEqualTo(RunResults.Status.PASSED);
        assertThat(first.attempts()).extracting(RunResults.Attempt::status)
                .containsExactly(RunResults.Status.FAILED, RunResults.Status.PASSED);
        assertThat(first.attempts().getFirst().failure()).isNotNull();
        assertThat(first.attempts().getFirst().failure().message()).isEqualTo("expected paid but was declined");
        assertThat(first.attempts().getFirst().failure().type()).isEqualTo("java.lang.AssertionError");
        assertThat(first.attempts().getFirst().published()).as("what the step published in the first attempt")
                .extracting(io.github.pickleflow.interchange.events.Published::node,
                        io.github.pickleflow.interchange.events.Published::type)
                .containsExactly(tuple("pays", Published.LOG));
        assertThat(first.attempts().get(1).published())
                .as("what came between the attempts, then after the last one ended")
                .extracting(io.github.pickleflow.interchange.events.Published::node,
                        io.github.pickleflow.interchange.events.Published::type)
                .containsExactly(tuple("s1", "com.acme.retrying"), tuple("s1", Published.ATTACHMENT));
        assertThat(Objects.requireNonNull(first.attempts().get(1).published().get(1).content()).body())
                .isEqualTo(new Base64("AQID"));
        assertThat(first.steps()).as("the last attempt's").extracting(RunResults.Step::name, RunResults.Step::line)
                .containsExactly(tuple("When the shopper pays", 8),
                        tuple("Then it is paid", 9));

        assertThat(reading.scenarios().get(1).name()).isEqualTo("Never");
        assertThat(reading.scenarios().get(1).status()).isEqualTo(RunResults.Status.SKIPPED);
        assertThat(reading.failures()).singleElement()
                .satisfies(failed -> assertThat(failed.get("uri")).isEqualTo("features/broken.feature"));
        assertThat(Objects.requireNonNull(reading.finished()).get("counts"))
                .isEqualTo(Map.of("passed", 1, "failed", 0, "pending", 0, "skipped", 1));
    }

    private static List<String> lines(Path file) throws IOException {
        return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of();
    }

    private static Result passed(long millis) {
        return new Result(Status.PASSED, null, Duration.ofMillis(millis));
    }

    private static Leaf step(String id, String name, URI uri, int line) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.STEP, name, null, uri, new Location(line, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> { });
    }

    @Test
    void recordsFeatureAndRuleHookFailuresEvenWithSkippedChildren(@TempDir Path dir) throws Exception {
        Leaf skipped = step("s1", "Given skipped", dir.resolve("f.feature").toUri(), 4);
        Container rule = new Container(new Descriptor("r1", Descriptor.Kind.RULE, "Broken Rule", "rule",
                dir.resolve("f.feature").toUri(), new Location(3, 3), List.of()), 0, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(skipped));
        Container feature = new Container(new Descriptor("f1", Descriptor.Kind.FEATURE, "Broken Feature", "feature",
                dir.resolve("f.feature").toUri(), new Location(1, 1), List.of()), 0, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(rule));
        Container run = new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature));

        Path file = dir.resolve("results.ndjson");
        try (Sessions.Report session = Sessions.results(file)) {
            session.on(new Started(run, NOW));
            session.on(new Started(feature, NOW));
            session.on(new Completed(skipped, new Result(Status.SKIPPED, null, Duration.ZERO), NOW));
            session.on(new Completed(rule,
                    new Result(Status.FAILED, new AssertionError("rule-hook-boom"), Duration.ofMillis(1)), NOW));
            session.on(new Completed(feature,
                    new Result(Status.FAILED, new AssertionError("feature-hook-boom"), Duration.ofMillis(2)), NOW));
            session.on(new Completed(run, new Result(Status.PASSED, null, Duration.ofMillis(5)), NOW));
        }

        List<Object> parsed = new ArrayList<>();
        for (String line : lines(file)) {
            parsed.add(JSON.readValue(line, Object.class));
        }
        RunResults.Reading reading = RunResults.read(parsed);
        assertThat(reading.failures()).hasSize(2);
        assertThat(Objects.requireNonNull(reading.finished()).get("status")).isEqualTo("FAILED");
    }
}
