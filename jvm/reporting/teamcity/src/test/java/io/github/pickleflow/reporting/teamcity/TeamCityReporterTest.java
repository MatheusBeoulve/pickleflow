package io.github.pickleflow.reporting.teamcity;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.ReportSession;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TeamCityReporterTest {

    @Test
    void disabledByDefaultAndEscapesSpecialCharacters() {
        Configuration empty = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        TeamCityReporter reporter = new TeamCityReporter();
        assertThat(reporter.id()).isEqualTo("teamcity");
        assertThat(reporter.enabled(empty)).isFalse();
        assertThat(ServiceMessages.escape("a|b'c\nd\re[f]g")).isEqualTo("a||b|'c|nd|re|[f|]g");
    }

    @Test
    void emitsHierarchyPassFailPendingSkippedAndLocationHints() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        TeamCitySession session = new TeamCitySession(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        Leaf pass = scenario("features/cart.feature:4", "Pass [1]", 4);
        Leaf fail = scenario("features/cart.feature:8", "Fail 'x'", 8);
        Leaf pending = scenario("features/cart.feature:12", "Pending", 12);
        Leaf skipped = scenario("features/cart.feature:16", "Skipped", 16);
        Container feature = new Container(
                new Descriptor("features/cart.feature:1", Descriptor.Kind.FEATURE, "Cart", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(pass, fail, pending, skipped));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        session.on(new Started(run, 1, now));
        session.on(new Started(feature, 1, now));

        session.on(new Started(pass, 1, now));
        session.on(new Completed(pass, 1, new Result(Status.PASSED, null, Duration.ofMillis(12)), now));

        session.on(new Started(fail, 1, now));
        session.on(new Completed(fail, 1, new Result(Status.FAILED, new AssertionError("boom|bad"), Duration.ofMillis(5)), now));

        session.on(new Started(pending, 1, now));
        session.on(new Completed(pending, 1, new Result(Status.PENDING, new PendingException("wip"), Duration.ofMillis(1)), now));

        session.on(new Completed(skipped, 1, new Result(Status.SKIPPED, null, Duration.ZERO), now));

        session.on(new Completed(feature, 1, new Result(Status.FAILED, new AssertionError("child failed"),
                Duration.ofMillis(20)), now));
        session.on(new Completed(run, 1, new Result(Status.FAILED, new AssertionError("child failed"),
                Duration.ofMillis(25)), now));

        String output = buffer.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .contains("\n##teamcity[testSuiteStarted nodeId='features/cart.feature:1' parentNodeId='0' name='Cart' "
                        + "locationHint='pickleflow://features/cart.feature:1']\n")
                .contains("##teamcity[testStarted nodeId='features/cart.feature:4' parentNodeId='features/cart.feature:1' "
                        + "name='Pass |[1|]' captureStandardOutput='false' locationHint='pickleflow://features/cart.feature:4']")
                .contains("##teamcity[testFinished nodeId='features/cart.feature:4' parentNodeId='features/cart.feature:1' "
                        + "name='Pass |[1|]' duration='12']")
                .contains("##teamcity[testFailed nodeId='features/cart.feature:8' parentNodeId='features/cart.feature:1' "
                        + "name='Fail |'x|'' message='boom||bad'")
                .doesNotContain("testFailed nodeId='features/cart.feature:8' parentNodeId='features/cart.feature:1' "
                        + "name='Fail |'x|'' message='boom||bad' duration=")
                .contains("##teamcity[testIgnored nodeId='features/cart.feature:12' parentNodeId='features/cart.feature:1' "
                        + "name='Pending' message='wip']")
                .contains("##teamcity[testStarted nodeId='features/cart.feature:16' parentNodeId='features/cart.feature:1' "
                        + "name='Skipped' captureStandardOutput='false' locationHint='pickleflow://features/cart.feature:16']")
                .contains("##teamcity[testIgnored nodeId='features/cart.feature:16' parentNodeId='features/cart.feature:1' "
                        + "name='Skipped' message='Skipped']")
                .contains("##teamcity[testFinished nodeId='features/cart.feature:16' parentNodeId='features/cart.feature:1' "
                        + "name='Skipped' duration='0']")
                .contains("##teamcity[testSuiteFinished nodeId='features/cart.feature:1' parentNodeId='0' name='Cart' "
                        + "duration='20']");
    }

    @Test
    void reportsRunContainerAndSuppressedCloseFailuresWithoutDuplicatingTestFailures() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        TeamCitySession session = new TeamCitySession(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        Leaf failing = scenario("features/hooks.feature:4", "Boom", 4);
        Container feature = new Container(
                new Descriptor("features/hooks.feature:1", Descriptor.Kind.FEATURE, "Hooks", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(failing));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        AssertionError testError = new AssertionError("scenario broke");
        IllegalStateException featureHookError = new IllegalStateException("feature teardown broke");
        IllegalStateException closeError = new IllegalStateException("close broke");
        AssertionError runWrapper = new AssertionError("1 node failed", testError);
        runWrapper.addSuppressed(closeError);

        session.on(new Started(run, 1, now));
        session.on(new Started(feature, 1, now));
        session.on(new Started(failing, 1, now));
        session.on(new Completed(failing, 1, new Result(Status.FAILED, testError, Duration.ofMillis(2)), now));
        session.on(new Completed(feature, 1, new Result(Status.FAILED, featureHookError, Duration.ofMillis(3)), now));
        session.on(new Completed(run, 1, new Result(Status.FAILED, runWrapper, Duration.ofMillis(4)), now));

        String output = buffer.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .contains("##teamcity[message nodeId='features/hooks.feature:1' text='feature teardown broke'")
                .contains("##teamcity[message nodeId='0' text='close broke'")
                .doesNotContain("##teamcity[message nodeId='0' text='1 node failed'");
    }

    @Test
    void handlesRetriesStepsBrokenFeaturesNullMessagesAndUnicodeEscaping() {
        assertThat(ServiceMessages.escape("\u0085\u2028\u2029")).isEqualTo("|x|l|p");

        Descriptor runDesc = new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of());
        Descriptor noLineDesc = new Descriptor("features/no-line.feature", Descriptor.Kind.FEATURE, "NoLine",
                null, null, Location.UNKNOWN, List.of());
        assertThat(ServiceMessages.locationHint(runDesc)).isEmpty();
        assertThat(ServiceMessages.locationHint(noLineDesc)).isEqualTo("pickleflow://features/no-line.feature");

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        TeamCitySession session = new TeamCitySession(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        Leaf step = new Leaf(new Descriptor("features/r.feature:5", Descriptor.Kind.STEP, "Given x", null, null,
                new Location(5, 5), List.of()), List.of(), List.of(), List.of(), lifetime -> {});
        Leaf retried = scenario("features/r.feature:4", "Flaky", 4);
        Leaf skippedAfterStart = scenario("features/r.feature:9", "Dynamic skip", 9);
        Leaf nullFailure = scenario("features/r.feature:12", "Null fail", 12);
        Leaf blankMsgFailure = scenario("features/r.feature:15", "Blank fail", 15);
        Leaf pendingNull = scenario("features/r.feature:18", "Pending null", 18);
        Leaf brokenFeature = new Leaf(new Descriptor("features/broken.feature:1", Descriptor.Kind.FEATURE,
                "Broken", "feature", null, new Location(1, 1), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container feature = new Container(
                new Descriptor("features/r.feature:1", Descriptor.Kind.FEATURE, "Retry", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(retried, skippedAfterStart, nullFailure, blankMsgFailure, pendingNull));
        Container run = new Container(runDesc, 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature, brokenFeature));

        session.on(new Started(run, 1, now));
        session.on(new Started(step, 1, now));
        session.on(new Completed(step, 1, new Result(Status.PASSED, null, Duration.ofMillis(1)), now));

        session.on(new Started(retried, 1, now));
        session.on(new Started(retried, 2, now));
        session.on(new Completed(retried, 2, new Result(Status.PASSED, null, Duration.ofMillis(8)), now));

        session.on(new Started(skippedAfterStart, 1, now));
        session.on(new Completed(skippedAfterStart, 1, new Result(Status.SKIPPED, null, Duration.ZERO), now));

        session.on(new Completed(nullFailure, 1, new Result(Status.FAILED, new AssertionError(), Duration.ZERO), now));
        session.on(new Completed(blankMsgFailure, 1, new Result(Status.FAILED, new RuntimeException("   "),
                Duration.ZERO), now));
        session.on(new Completed(pendingNull, 1, new Result(Status.PENDING, new PendingException(), Duration.ZERO), now));
        session.on(new Completed(brokenFeature, 1, new Result(Status.FAILED, new IllegalStateException("parse"),
                Duration.ofMillis(2)), now));

        // Duplicate suppressed throwable is emitted only once.
        IllegalStateException sharedClose = new IllegalStateException("shared close");
        AssertionError runError = new AssertionError("run");
        runError.addSuppressed(sharedClose);
        session.on(new Completed(run, 1, new Result(Status.FAILED, runError, Duration.ofMillis(10)), now));
        session.on(new Completed(run, 1, new Result(Status.FAILED, runError, Duration.ofMillis(10)), now));

        String output = buffer.toString(StandardCharsets.UTF_8);
        assertThat(output.split("##teamcity\\[testStarted nodeId='features/r.feature:4'", -1)).hasSize(2);
        assertThat(output.split("##teamcity\\[message nodeId='0' text='shared close'", -1)).hasSize(2);
        assertThat(output)
                .doesNotContain("Given x")
                .contains("##teamcity[testIgnored nodeId='features/r.feature:9' parentNodeId='features/r.feature:1' "
                        + "name='Dynamic skip' message='Skipped']")
                .contains("##teamcity[testFinished nodeId='features/r.feature:9' parentNodeId='features/r.feature:1' "
                        + "name='Dynamic skip' duration='0']")
                .contains("##teamcity[testFailed nodeId='features/r.feature:12' parentNodeId='features/r.feature:1' "
                        + "name='Null fail' message='java.lang.AssertionError'")
                .contains("##teamcity[testFailed nodeId='features/r.feature:15' parentNodeId='features/r.feature:1' "
                        + "name='Blank fail' message='java.lang.RuntimeException'")
                .contains("##teamcity[testIgnored nodeId='features/r.feature:18' parentNodeId='features/r.feature:1' "
                        + "name='Pending null' message='not implemented yet']")
                .contains("##teamcity[testFailed nodeId='features/broken.feature:1' parentNodeId='0' "
                        + "name='Broken' message='parse'");
    }

    @Test
    void reportsRunFailureOnlyWhenNotCausedByAlreadyReportedTest() {
        Descriptor runDesc = new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of());
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        ByteArrayOutputStream noTestsBuffer = new ByteArrayOutputStream();
        TeamCitySession noTestsSession = new TeamCitySession(
                new PrintStream(noTestsBuffer, true, StandardCharsets.UTF_8));
        Container emptyRun = new Container(runDesc, 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of());
        noTestsSession.on(new Started(emptyRun, 1, now));
        noTestsSession.on(new Completed(emptyRun, 1,
                new Result(Status.FAILED, new IllegalStateException("run hook boom"), Duration.ZERO), now));
        assertThat(noTestsBuffer.toString(StandardCharsets.UTF_8))
                .contains("##teamcity[message nodeId='0' text='run hook boom'")
                .contains("status='ERROR']");

        ByteArrayOutputStream withFailedTestBuffer = new ByteArrayOutputStream();
        TeamCitySession withFailedTestSession = new TeamCitySession(
                new PrintStream(withFailedTestBuffer, true, StandardCharsets.UTF_8));
        Leaf failing = scenario("f.feature:2", "Fail", 2);
        AssertionError childBoom = new AssertionError("boom");
        withFailedTestSession.on(new Completed(failing, 1,
                new Result(Status.FAILED, childBoom, Duration.ZERO), now));
        withFailedTestSession.on(new Completed(emptyRun, 1,
                new Result(Status.FAILED, new AssertionError("1 node failed", childBoom), Duration.ZERO), now));
        assertThat(withFailedTestBuffer.toString(StandardCharsets.UTF_8))
                .doesNotContain("1 node failed");
    }

    @Test
    void writesScenariosAsTestsUnlessTheStepsKeyAsksForTheTree() throws Exception {
        Around hook = new Around("Hooks.open", Execution::proceed);
        Leaf step = new Leaf(new Descriptor("tree.feature:4", Descriptor.Kind.STEP, "Given a cart", null, null,
                new Location(4, 5), List.of()), List.of(), List.of(), List.of(), lifetime -> { });
        Container scenario = new Container(new Descriptor("tree.feature:3", Descriptor.Kind.SCENARIO, "Cart",
                "scenario", null, new Location(3, 3), List.of()), 1, OnChildFailure.STOP, List.of(), List.of(hook),
                List.of(), List.of(step));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");
        Result passed = new Result(Status.PASSED, null, Duration.ofMillis(1));
        List<Event> events = List.of(new Started(run, 1, now), new Started(scenario, 1, now),
                new AroundStarted(scenario, 1, hook, now), new Started(step, 1, now),
                new Completed(step, 1, passed, now), new AroundFinished(scenario, 1, hook, passed, now),
                new Completed(scenario, 1, passed, now), new Completed(run, 1, passed, now));

        for (Map<String, Object> settings : List.<Map<String, Object>>of(Map.of(),
                Map.of(TeamCityReporter.STEPS_KEY, false))) {
            String output = report(settings, events);
            assertThat(output)
                    .as("scenarios are TeamCity's tests, steps and arounds not reported, with %s", settings)
                    .contains("##teamcity[testStarted nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                            + "captureStandardOutput='false' locationHint='pickleflow://tree.feature:3']")
                    .contains("##teamcity[testFinished nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                            + "duration='1']")
                    .doesNotContain("Given a cart")
                    .doesNotContain("Hooks.open");
        }

        assertThat(report(Map.of(TeamCityReporter.STEPS_KEY, true), events))
                .as("for an IDE's tree, the scenario is a suite, the around and the step its nodes")
                .contains("##teamcity[testSuiteStarted nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                        + "locationHint='pickleflow://tree.feature:3' metainfo='scenario']")
                .contains("##teamcity[testSuiteStarted nodeId='tree.feature:3/Hooks.open' "
                        + "parentNodeId='tree.feature:3' name='Hooks.open' metainfo='around']")
                .contains("##teamcity[testStarted nodeId='tree.feature:4' parentNodeId='tree.feature:3/Hooks.open' "
                        + "name='Given a cart' captureStandardOutput='false' "
                        + "locationHint='pickleflow://tree.feature:4' metainfo='step']");
    }

    /** What the reporter writes of {@code events} in a run configured with {@code settings}. */
    private static String report(Map<String, Object> settings, List<Event> events) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        TeamCityReporter reporter = new TeamCityReporter(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Configuration configuration = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.ofNullable(settings.get(key)).map(clazz::cast);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        try (ReportSession session = reporter.open(new ConfiguredLifetime(configuration))) {
            events.forEach(session::on);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    /** A run lifetime holding only its configuration. */
    private record ConfiguredLifetime(Configuration configuration) implements Lifetime {

        @Override
        public <T> T getInstance(Class<T> type) {
            if (type == Configuration.class) {
                return type.cast(configuration);
            }
            throw new NoSuchElementException(type.getName());
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            return type == Configuration.class ? Optional.of(type.cast(configuration)) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void onClose(AutoCloseable resource) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Lifetime open(String scope) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }

    private static Leaf scenario(String id, String name, int line) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null,
                new Location(line, 3), List.of()), List.of(), List.of(), List.of(), lifetime -> {});
    }

    @Test
    void doesNotEmitTestIgnoredBeforeUnstartedParentSuiteStarts() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        TeamCitySession session = new TeamCitySession(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        Leaf skipped = scenario("f.feature:5", "Skipped child", 5);
        Container rule = new Container(
                new Descriptor("f.feature:3", Descriptor.Kind.RULE, "Rule", "rule", null,
                        new Location(3, 3), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(skipped));
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Feature", "feature", null,
                        new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(rule));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        session.on(new Started(run, 1, now));
        session.on(new Started(feature, 1, now));
        session.on(new Completed(skipped, 1, new Result(Status.SKIPPED, null, Duration.ZERO), now));
        session.on(new Completed(rule, 1,
                new Result(Status.FAILED, new AssertionError("rule-boom"), Duration.ZERO), now));
        session.on(new Completed(feature, 1,
                new Result(Status.FAILED, new AssertionError("feature-boom"), Duration.ZERO), now));
        session.on(new Completed(run, 1,
                new Result(Status.FAILED, new AssertionError("run-boom"), Duration.ZERO), now));

        String output = buffer.toString(StandardCharsets.UTF_8);
        int suiteStart = output.indexOf("testSuiteStarted nodeId='f.feature:3'");
        int testStart = output.indexOf("testStarted nodeId='f.feature:5'");
        int testIgnored = output.indexOf("testIgnored nodeId='f.feature:5'");
        int testFinished = output.indexOf("testFinished nodeId='f.feature:5'");
        assertThat(suiteStart).isNotNegative();
        assertThat(testStart).isGreaterThan(suiteStart);
        assertThat(testIgnored).isGreaterThan(testStart);
        assertThat(testFinished).isGreaterThan(testIgnored);
    }
}
