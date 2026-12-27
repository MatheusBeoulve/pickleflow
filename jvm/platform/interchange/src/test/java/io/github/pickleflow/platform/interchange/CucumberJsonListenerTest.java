package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.reporting.CucumberJsonListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A run is written as Cucumber writes its JSON report, from the run's events alone. */
class CucumberJsonListenerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    private static final URI DIR = URI.create("file:/work/shop/");
    private static final URI CART = URI.create("file:/work/shop/features/cart.feature");

    @Test
    void writesFeaturesBackgroundsScenariosAndStepsAsCucumberDoes() throws Exception {
        Leaf opens = step("b1", "Given a cart", 4);
        Leaf adds = step("s1/1", "When tea is added", 8);
        Leaf has = step("s1/2", "Then the cart has 1 item", 9);
        Container adding = scenario("s1", "Adding tea", 7, List.of("@cart", "@smoke"), opens, adds, has);
        Container feature = container("f1", Descriptor.Kind.FEATURE, "Shopping cart", 2, List.of("@cart"), adding);
        Container run = run(feature);

        String json = written(session -> {
            session.on(new Started(run, NOW));
            session.on(new Started(adding, Instant.parse("2026-12-18T10:00:01Z")));
            passes(session, opens, Duration.ofMillis(2));
            passes(session, adds, Duration.ofNanos(1500));
            session.on(new Started(has, NOW));
            session.on(new Finished(has, new Result(Status.FAILED, new AssertionError("expected 1 but was 0"),
                    Duration.ofMillis(1)), NOW));
            session.on(new Completed(has, new Result(Status.FAILED, new AssertionError("expected 1 but was 0"),
                    Duration.ofMillis(1)), NOW));
            completes(session, adding, Status.FAILED);
            completes(session, feature, Status.FAILED);
            completes(session, run, Status.FAILED);
        });

        JsonNode written = JSON.readTree(json);
        assertThat(written.size()).isEqualTo(1);
        JsonNode cart = written.get(0);
        assertThat(cart.get("uri").asString()).as("relative to the working directory, as Cucumber writes it")
                .isEqualTo("file:features/cart.feature");
        assertThat(cart.get("id").asString()).isEqualTo("shopping-cart");
        assertThat(cart.get("keyword").asString()).isEqualTo("Feature");
        assertThat(cart.get("line").asInt()).isEqualTo(2);
        assertThat(cart.get("tags").get(0).get("name").asString()).isEqualTo("@cart");

        JsonNode background = cart.get("elements").get(0);
        assertThat(background.get("type").asString()).isEqualTo("background");
        assertThat(background.get("line").asInt()).as("the line above its first step").isEqualTo(3);
        assertThat(background.get("steps").get(0).get("keyword").asString()).isEqualTo("Given ");
        assertThat(background.get("steps").get(0).get("name").asString()).isEqualTo("a cart");
        assertThat(background.get("steps").get(0).get("result").get("duration").asLong()).isEqualTo(2_000_000);

        JsonNode scenario = cart.get("elements").get(1);
        assertThat(scenario.get("type").asString()).isEqualTo("scenario");
        assertThat(scenario.get("keyword").asString()).isEqualTo("Scenario");
        assertThat(scenario.get("id").asString()).isEqualTo("shopping-cart;adding-tea");
        assertThat(scenario.get("start_timestamp").asString()).isEqualTo("2026-12-18T10:00:01.000Z");
        assertThat(scenario.get("tags").findValuesAsString("name")).containsExactly("@cart", "@smoke");
        assertThat(scenario.get("steps").size()).as("the background's step is not the scenario's").isEqualTo(2);
        assertThat(scenario.get("steps").get(0).get("result").get("duration").asLong()).isEqualTo(1500);
        JsonNode failed = scenario.get("steps").get(1).get("result");
        assertThat(failed.get("status").asString()).isEqualTo("failed");
        assertThat(failed.get("error_message").asString())
                .startsWith("java.lang.AssertionError: expected 1 but was 0");
    }

    @Test
    void writesOutlineRowsAndRuleScenariosWithTheIdsCucumberGivesThem() throws Exception {
        Container row1 = scenario("r1", "Adding 1", 9, List.of(), step("r1/1", "When 1 is added", 4));
        Container row2 = scenario("r2", "Adding 2", 10, List.of(), step("r2/1", "When 2 is added", 4));
        Container examples = container("e1", Descriptor.Kind.EXAMPLES, "Small, ones", 7, List.of(), row1, row2);
        Container outline = container("o1", Descriptor.Kind.OUTLINE, "Adding <n>", 3, List.of(), examples);
        Container ruled = scenario("s1", "It's ruled", 14, List.of(), step("s1/1", "Then it holds", 15));
        Container rule = container("u1", Descriptor.Kind.RULE, "A rule", 12, List.of(), ruled);
        Container feature = container("f1", Descriptor.Kind.FEATURE, "Sums", 1, List.of(), outline, rule);
        Container run = run(feature);

        JsonNode elements = JSON.readTree(written(session -> completes(session, run, Status.PASSED)))
                .get(0).get("elements");

        assertThat(elements.findValuesAsString("id"))
                .as("the outline's, its examples' and the row's place in the table, the header being 1; a rule's "
                        + "scenario with no feature id")
                .containsExactly("sums;adding-<n>;small--ones;2", "sums;adding-<n>;small--ones;3", ";it-s-ruled");
        assertThat(elements.get(0).get("keyword").asString()).isEqualTo("Scenario Outline");
        assertThat(elements.get(0).has("tags")).as("no tags, no list, as Cucumber writes it").isFalse();
        assertThat(elements.get(0).get("steps").get(0).get("result").get("status").asString())
                .as("a step that did not run").isEqualTo("skipped");
        assertThat(elements.get(0).get("steps").get(0).has("start_timestamp")).isFalse();
    }

    @Test
    void writesWhatWasPublishedWithTheStepRunningAndTheLastAttemptOnly() throws Exception {
        Leaf shoots = step("s1/1", "When the page is shot", 4);
        Leaf logs = step("s1/2", "Then it is logged", 5);
        Container scenario = scenario("s1", "Shots", 3, List.of(), shoots, logs);
        Container feature = container("f1", Descriptor.Kind.FEATURE, "Pages", 1, List.of(), scenario);
        Container run = run(feature);

        String json = written(session -> {
            session.on(new Started(run, NOW));
            session.on(new Started(scenario, NOW));
            session.on(new Started(shoots, NOW));
            session.on(new Published(scenario, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("the first attempt")), NOW));
            session.on(new Finished(shoots, new Result(Status.FAILED, new AssertionError("flaky"), Duration.ZERO),
                    NOW));
            session.on(new Finished(scenario, new Result(Status.FAILED, new AssertionError("flaky"), Duration.ZERO),
                    NOW));
            session.on(new Started(scenario, NOW));
            session.on(new Started(shoots, NOW));
            session.on(new Published(scenario, Published.ATTACHMENT, Map.of("name", new Value.Text("page")),
                    new Content("image/png", new Content.Binary(new byte[] {1, 2, 3})), NOW));
            session.on(new Published(shoots, Published.ATTACHMENT, Map.of(),
                    new Content("text/html", new Content.Text("<p>")), NOW));
            passes(session, shoots, Duration.ofMillis(1));
            session.on(new Started(logs, NOW));
            session.on(new Published(logs, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("all good")), NOW));
            session.on(new Published(logs, "com.acme.unknown", Map.of(), null, NOW));
            passes(session, logs, Duration.ofMillis(1));
            completes(session, scenario, Status.PASSED);
            completes(session, feature, Status.PASSED);
            completes(session, run, Status.PASSED);
        });

        JsonNode steps = JSON.readTree(json).get(0).get("elements").get(0).get("steps");
        JsonNode embeddings = steps.get(0).get("embeddings");
        assertThat(embeddings.size()).as("the scenario's, with the step running, and the step's own").isEqualTo(2);
        assertThat(embeddings.get(0).get("data").asString()).isEqualTo("AQID");
        assertThat(embeddings.get(0).get("mime_type").asString()).isEqualTo("image/png");
        assertThat(embeddings.get(0).get("name").asString()).isEqualTo("page");
        assertThat(embeddings.get(1).get("data").asString()).as("text, as its UTF-8 bytes").isEqualTo("PHA+");
        assertThat(embeddings.get(1).has("name")).isFalse();
        assertThat(steps.get(0).has("output")).as("the first attempt's log is gone with it").isFalse();
        assertThat(steps.get(1).get("output").get(0).asString()).isEqualTo("all good");
    }

    @Test
    void writesAScenarioFailingWithNoStepFailingAsAFailedHook() throws Exception {
        Leaf before = step("s1/1", "Given a cart", 4);
        Container failsBefore = scenario("s1", "Fails before", 3, List.of(), before);
        Leaf after = step("s2/1", "Given a cart", 7);
        Container failsAfter = scenario("s2", "Fails after", 6, List.of(), after);
        Container feature = container("f1", Descriptor.Kind.FEATURE, "Hooks", 1, List.of(), failsBefore, failsAfter);
        Container run = run(feature);

        String json = written(session -> {
            session.on(new Completed(before, new Result(Status.SKIPPED, null, Duration.ZERO), NOW));
            session.on(new Completed(failsBefore, new Result(Status.FAILED, new AssertionError("before failed"),
                    Duration.ofMillis(1)), NOW));
            passes(session, after, Duration.ofMillis(1));
            session.on(new Completed(failsAfter, new Result(Status.FAILED, new AssertionError("after failed"),
                    Duration.ofMillis(1)), NOW));
            completes(session, feature, Status.FAILED);
            completes(session, run, Status.FAILED);
        });

        JsonNode elements = JSON.readTree(json).get(0).get("elements");
        assertThat(elements.get(0).has("after")).isFalse();
        JsonNode beforeHook = elements.get(0).get("before").get(0).get("result");
        assertThat(beforeHook.get("status").asString()).as("no step ran: a before hook").isEqualTo("failed");
        assertThat(beforeHook.get("error_message").asString()).startsWith("java.lang.AssertionError: before failed");
        assertThat(elements.get(1).has("before")).isFalse();
        assertThat(elements.get(1).get("after").get(0).get("result").get("error_message").asString())
                .as("its steps passed: an after hook").startsWith("java.lang.AssertionError: after failed");
        assertThat(JSON.readTree(json).size()).as("not a failure outside every scenario").isEqualTo(1);
    }

    @Test
    void writesWhatFailedOutsideEveryScenarioAsCucumberWritesAFailedRun() throws Exception {
        Container fine = scenario("s1", "Fine", 3, List.of(), step("s1/1", "Then it is fine", 4));
        Container feature = container("f1", Descriptor.Kind.FEATURE, "Fine", 1, List.of(), fine);
        Leaf broken = new Leaf(new Descriptor("broken", Descriptor.Kind.FEATURE, "broken.feature", null,
                URI.create("file:/elsewhere/broken.feature"), Location.UNKNOWN, List.of()), List.of(), List.of(),
                List.of(), lifetime -> { });
        Container run = run(feature, broken);

        String json = written(session -> {
            completes(session, fine, Status.PASSED);
            completes(session, feature, Status.PASSED);
            session.on(new Completed(broken, new Result(Status.FAILED, new AssertionError("cannot be read"),
                    Duration.ZERO), NOW));
            completes(session, run, Status.FAILED);
        });

        JsonNode written = JSON.readTree(json);
        assertThat(written.findValuesAsString("name")).contains("Fine", "Test run failed");
        JsonNode failure = written.get(1);
        assertThat(failure.get("id").asString()).isEqualTo("failure");
        JsonNode step = failure.get("elements").get(0).get("steps").get(0);
        assertThat(step.get("name").asString()).isEqualTo("broken.feature");
        assertThat(step.get("result").get("status").asString()).isEqualTo("failed");
        assertThat(step.get("result").get("error_message").asString())
                .startsWith("java.lang.AssertionError: cannot be read");
    }

    @Test
    void correlatesDuplicateHookNamesAndStepHookPublicationsByIndex() throws Exception {
        Around firstSmoke = new Around("@smoke", Around.Kind.AROUND, Around.Phase.BEFORE, "Hooks.first()",
                execution -> execution.proceed());
        Around secondSmoke = new Around("@smoke", Around.Kind.AROUND, Around.Phase.BEFORE, "Hooks.second()",
                execution -> execution.proceed());
        Around afterStep = new Around("@stepped", Around.Kind.AROUND, Around.Phase.AFTER, "Hooks.afterStep()",
                execution -> execution.proceed());
        Around beforeStep = new Around("@stepped", Around.Kind.AROUND, Around.Phase.BEFORE, "Hooks.beforeStep()",
                execution -> execution.proceed());
        Leaf step = new Leaf(new Descriptor("s1/1", Descriptor.Kind.STEP, "Given something", null, CART,
                new Location(5, 5), List.of()), List.of(), List.of(afterStep, beforeStep), List.of(),
                lifetime -> { });
        Container scenario = new Container(new Descriptor("s1", Descriptor.Kind.SCENARIO, "Hooks", "scenario", CART,
                new Location(4, 3), List.of()), 1, OnChildFailure.STOP, List.of(),
                List.of(firstSmoke, secondSmoke), List.of(), List.of(step));
        Container feature = container("f1", Descriptor.Kind.FEATURE, "Hooks", 1, List.of(), scenario);
        Container run = run(feature);
        Result passed = new Result(Status.PASSED, null, Duration.ofMillis(1));

        String json = written(session -> {
            session.on(new Started(run, NOW));
            session.on(new Started(scenario, NOW));
            session.on(new AroundStarted(scenario, firstSmoke, 0, NOW));
            session.on(new Published(scenario, 0, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("first")), NOW));
            session.on(new AroundStarted(scenario, secondSmoke, 1, NOW));
            session.on(new Published(scenario, 1, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("second")), NOW));
            session.on(new Started(step, NOW));
            session.on(new AroundStarted(step, afterStep, 0, NOW));
            session.on(new AroundStarted(step, beforeStep, 1, NOW));
            session.on(new Published(step, 1, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("before-step")), NOW));
            session.on(new Published(step, -1, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("step-body")), NOW));
            session.on(new AroundFinished(step, beforeStep, 1, passed, NOW, passed));
            session.on(new Published(step, 0, Published.LOG, Map.of(),
                    new Content("text/plain", new Content.Text("after-step")), NOW));
            session.on(new AroundFinished(step, afterStep, 0, passed, NOW, passed));
            session.on(new Finished(step, passed, NOW));
            session.on(new Completed(step, passed, NOW));
            session.on(new AroundFinished(scenario, secondSmoke, 1, passed, NOW, passed));
            session.on(new AroundFinished(scenario, firstSmoke, 0, passed, NOW, passed));
            session.on(new Finished(scenario, passed, NOW));
            session.on(new Completed(scenario, passed, NOW));
            completes(session, feature, Status.PASSED);
            completes(session, run, Status.PASSED);
        });

        JsonNode el = JSON.readTree(json).get(0).get("elements").get(0);
        assertThat(el.get("before").get(0).get("match").get("location").asString()).isEqualTo("Hooks.first()");
        assertThat(el.get("before").get(0).get("output").get(0).asString()).isEqualTo("first");
        assertThat(el.get("before").get(1).get("match").get("location").asString()).isEqualTo("Hooks.second()");
        assertThat(el.get("before").get(1).get("output").get(0).asString()).isEqualTo("second");

        JsonNode reportedStep = el.get("steps").get(0);
        assertThat(reportedStep.get("output").get(0).asString()).isEqualTo("step-body");
        assertThat(reportedStep.get("before").get(0).get("match").get("location").asString())
                .isEqualTo("Hooks.beforeStep()");
        assertThat(reportedStep.get("before").get(0).get("output").get(0).asString()).isEqualTo("before-step");
        assertThat(reportedStep.get("after").get(0).get("match").get("location").asString())
                .isEqualTo("Hooks.afterStep()");
        assertThat(reportedStep.get("after").get(0).get("output").get(0).asString()).isEqualTo("after-step");
    }

    @Test
    void roundTripsSourceMetadataThroughEventsFileToCucumberJson(@TempDir Path tempDir) throws Exception {
        Around before = new Around("@hook", Around.Kind.AROUND, Around.Phase.BEFORE, "Hooks.open()",
                execution -> execution.proceed());
        Descriptor.Source stepSource = new Descriptor.Source("Dado", "", List.of(),
                new DocString("text/plain", "payload", "\"\"\"", 6),
                new DataTable(List.of(List.of("k", "v"), List.of("a", "1"))), false, null);
        Descriptor.Match match = new Descriptor.Match("Steps.given(int)",
                List.of(new Descriptor.Argument("1", 0)));
        Leaf step = new Leaf(new Descriptor("features/cart.feature:5@4", Descriptor.Kind.STEP, "Dado algo", null,
                CART, new Location(5, 5), List.of(), stepSource, match), List.of(), List.of(), List.of(),
                lifetime -> { });
        Descriptor.Source scenarioSource = new Descriptor.Source("Cenário", "Desc", List.of(), null, null, false,
                null);
        Container scenario = new Container(new Descriptor("features/cart.feature:4", Descriptor.Kind.SCENARIO,
                "Compras", "scenario", CART, new Location(4, 3), List.of(), scenarioSource, null), 1,
                OnChildFailure.STOP, List.of(), List.of(before), List.of(), List.of(step));
        Descriptor.Source featureSource = new Descriptor.Source("Funcionalidade", "F desc",
                List.of(new Tag("cart", Map.of(), 1, 1)), null, null, false,
                new Descriptor.Heading("Contexto", "Base", "B desc", 2));
        Container feature = new Container(new Descriptor("features/cart.feature:1", Descriptor.Kind.FEATURE,
                "Carrinho", "feature", CART, new Location(1, 1), List.of(new Tag("cart", Map.of(), 1, 1)),
                featureSource, null), 1, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Container run = run(feature);
        Result passed = new Result(Status.PASSED, null, Duration.ofMillis(1));

        Path eventsFile = tempDir.resolve("events.ndjson");
        try (Sessions.Report session = Sessions.events(eventsFile)) {
            session.on(new Started(run, NOW));
            session.on(new Started(scenario, NOW));
            session.on(new AroundStarted(scenario, before, 0, NOW));
            passes(session, step, Duration.ofMillis(1));
            session.on(new AroundFinished(scenario, before, 0, passed, NOW, passed));
            completes(session, scenario, Status.PASSED);
            completes(session, feature, Status.PASSED);
            completes(session, run, Status.PASSED);
        }

        List<Object> parsed = new ArrayList<>();
        for (String line : Files.readAllLines(eventsFile, StandardCharsets.UTF_8)) {
            parsed.add(JSON.readValue(line, Object.class));
        }
        RunEvents.Reading reading = RunEvents.read(parsed);
        assertThat(reading.problems()).isEmpty();

        StringBuilder out = new StringBuilder();
        try (CucumberJsonListener listener = new CucumberJsonListener(out, null)) {
            for (RunEvent event : reading.events()) {
                listener.on(event);
            }
        }

        JsonNode feat = JSON.readTree(out.toString()).get(0);
        assertThat(feat.get("keyword").asString()).isEqualTo("Funcionalidade");
        assertThat(feat.get("description").asString()).isEqualTo("F desc");
        assertThat(feat.get("tags").get(0).get("location").get("line").asInt()).isEqualTo(1);
        JsonNode bg = feat.get("elements").get(0);
        assertThat(bg.get("type").asString()).isEqualTo("background");
        assertThat(bg.get("keyword").asString()).isEqualTo("Contexto");
        JsonNode scen = feat.get("elements").get(1);
        assertThat(scen.get("keyword").asString()).isEqualTo("Cenário");
        assertThat(scen.get("before").get(0).get("match").get("location").asString()).isEqualTo("Hooks.open()");
        JsonNode st = scen.get("steps").get(0);
        assertThat(st.get("doc_string").get("value").asString()).isEqualTo("payload");
        assertThat(st.get("rows").get(0).get("cells").get(0).asString()).isEqualTo("k");
        assertThat(st.get("match").get("location").asString()).isEqualTo("Steps.given(int)");
    }

    @Test
    void writesNothingForARunWhosePlanItWasNotToldOf() throws Exception {
        StringBuilder out = new StringBuilder();
        Sessions.cucumberJson(out, DIR).close();
        assertThat(out).isEmpty();
    }

    private interface Events {
        void tell(Sessions.Report session) throws Exception;
    }

    private static String written(Events events) throws Exception {
        StringBuilder out = new StringBuilder();
        try (Sessions.Report session = Sessions.cucumberJson(out, DIR)) {
            events.tell(session);
        }
        return out.toString();
    }

    private static void passes(Sessions.Report session, Node node, Duration took) {
        session.on(new Started(node, NOW));
        session.on(new Finished(node, new Result(Status.PASSED, null, took), NOW));
        session.on(new Completed(node, new Result(Status.PASSED, null, took), NOW));
    }

    private static void completes(Sessions.Report session, Node node, Status status) {
        Throwable failure = status == Status.FAILED ? new AssertionError("failed") : null;
        session.on(new Completed(node, new Result(status, failure, Duration.ofMillis(1)), NOW));
    }

    private static Leaf step(String id, String name, int line) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.STEP, name, null, CART, new Location(line, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> { });
    }

    private static Container scenario(String id, String name, int line, List<String> tags, Node... steps) {
        return new Container(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", CART,
                new Location(line, 3), tags.stream().map(tag -> new Tag(tag, Map.of(), line - 1, 3)).toList()), 0,
                OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(steps));
    }

    private static Container container(String id, Descriptor.Kind kind, String name, int line, List<String> tags,
                                       Node... children) {
        return new Container(new Descriptor(id, kind, name, null, CART, new Location(line, 1),
                tags.stream().map(tag -> new Tag(tag, Map.of(), line - 1, 1)).toList()), 0, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(children));
    }

    private static Container run(Node... features) {
        return new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN,
                List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(features));
    }
}
