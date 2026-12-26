package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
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
import io.github.pickleflow.reporting.TeamCityListener;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TeamCityListenerTest {

    @Test
    void emitsHierarchyPassFailPendingSkippedAndLocationHints() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Sessions.Report session = Sessions.teamCity(new PrintStream(buffer, true, StandardCharsets.UTF_8));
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

        session.on(new Started(run, now));
        session.on(new Started(feature, now));

        session.on(new Started(pass, now));
        session.on(new Completed(pass, new Result(Status.PASSED, null, Duration.ofMillis(12)), now));

        session.on(new Started(fail, now));
        session.on(new Completed(fail, new Result(Status.FAILED, new AssertionError("boom|bad"), Duration.ofMillis(5)), now));

        session.on(new Started(pending, now));
        session.on(new Completed(pending, new Result(Status.PENDING, new PendingException("wip"), Duration.ofMillis(1)), now));

        session.on(new Completed(skipped, new Result(Status.SKIPPED, null, Duration.ZERO), now));

        session.on(new Completed(feature, new Result(Status.FAILED, new AssertionError("child failed"),
                Duration.ofMillis(20)), now));
        session.on(new Completed(run, new Result(Status.FAILED, new AssertionError("child failed"),
                Duration.ofMillis(25)), now));

        String output = withoutFlows(buffer);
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
        Sessions.Report session = Sessions.teamCity(new PrintStream(buffer, true, StandardCharsets.UTF_8));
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

        session.on(new Started(run, now));
        session.on(new Started(feature, now));
        session.on(new Started(failing, now));
        session.on(new Completed(failing, new Result(Status.FAILED, testError, Duration.ofMillis(2)), now));
        session.on(new Completed(feature, new Result(Status.FAILED, featureHookError, Duration.ofMillis(3)), now));
        session.on(new Completed(run, new Result(Status.FAILED, runWrapper, Duration.ofMillis(4)), now));

        String output = withoutFlows(buffer);
        assertThat(output)
                .contains("##teamcity[message nodeId='features/hooks.feature:1' text='feature teardown broke'")
                .contains("##teamcity[message nodeId='0' text='close broke'")
                .doesNotContain("##teamcity[message nodeId='0' text='1 node failed'");
    }

    @Test
    void handlesRetriesStepsBrokenFeaturesNullMessagesAndUnicodeEscaping() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Sessions.Report session = Sessions.teamCity(new PrintStream(buffer, true, StandardCharsets.UTF_8));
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
        Descriptor runDesc = new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of());
        Container run = new Container(runDesc, 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature, brokenFeature));

        session.on(new Started(run, now));
        session.on(new Started(step, now));
        session.on(new Completed(step, new Result(Status.PASSED, null, Duration.ofMillis(1)), now));

        session.on(new Started(retried, now));
        session.on(new Started(retried, now));
        session.on(new Completed(retried, new Result(Status.PASSED, null, Duration.ofMillis(8)), now));

        session.on(new Started(skippedAfterStart, now));
        session.on(new Completed(skippedAfterStart, new Result(Status.SKIPPED, null, Duration.ZERO), now));

        session.on(new Completed(nullFailure, new Result(Status.FAILED, new AssertionError(), Duration.ZERO), now));
        session.on(new Completed(blankMsgFailure, new Result(Status.FAILED, new RuntimeException("   "),
                Duration.ZERO), now));
        session.on(new Completed(pendingNull, new Result(Status.PENDING, new PendingException(), Duration.ZERO), now));
        session.on(new Completed(brokenFeature, new Result(Status.FAILED, new IllegalStateException("parse"),
                Duration.ofMillis(2)), now));

        // Duplicate suppressed throwable is emitted only once.
        IllegalStateException sharedClose = new IllegalStateException("shared close");
        AssertionError runError = new AssertionError("run");
        runError.addSuppressed(sharedClose);
        session.on(new Completed(run, new Result(Status.FAILED, runError, Duration.ofMillis(10)), now));
        session.on(new Completed(run, new Result(Status.FAILED, runError, Duration.ofMillis(10)), now));

        String output = withoutFlows(buffer);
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
        Sessions.Report noTestsSession = Sessions.teamCity(
                new PrintStream(noTestsBuffer, true, StandardCharsets.UTF_8));
        Container emptyRun = new Container(runDesc, 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of());
        noTestsSession.on(new Started(emptyRun, now));
        noTestsSession.on(new Completed(emptyRun,
                new Result(Status.FAILED, new IllegalStateException("run hook boom"), Duration.ZERO), now));
        assertThat(noTestsBuffer.toString(StandardCharsets.UTF_8))
                .contains("##teamcity[message nodeId='0' text='run hook boom'")
                .contains("status='ERROR']");

        ByteArrayOutputStream withFailedTestBuffer = new ByteArrayOutputStream();
        Sessions.Report withFailedTestSession = Sessions.teamCity(
                new PrintStream(withFailedTestBuffer, true, StandardCharsets.UTF_8));
        Leaf failing = scenario("f.feature:2", "Fail", 2);
        AssertionError childBoom = new AssertionError("boom");
        withFailedTestSession.on(new Completed(failing,
                new Result(Status.FAILED, childBoom, Duration.ZERO), now));
        Container runWithFailing = new Container(runDesc, 0, OnChildFailure.CONTINUE, List.of(), List.of(),
                List.of(), List.of(failing));
        withFailedTestSession.on(new Completed(runWithFailing,
                new Result(Status.FAILED, new AssertionError("1 node failed", childBoom), Duration.ZERO), now));
        assertThat(withFailedTestBuffer.toString(StandardCharsets.UTF_8))
                .doesNotContain("1 node failed");
    }

    @Test
    void writesScenariosAsTestsUnlessAskedForTheTree() throws Exception {
        Around hook = new Around("Hooks.open", Around.Kind.AROUND, Execution::proceed);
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
        List<Event> events = List.of(new Started(run, now), new Started(scenario, now),
                new AroundStarted(scenario, hook, now), new Started(step, now),
                new Completed(step, passed, now), new AroundFinished(scenario, hook, passed, now),
                new Completed(scenario, passed, now), new Completed(run, passed, now));

        assertThat(report(TeamCityListener.Detail.SCENARIOS, events))
                    .as("scenarios are TeamCity's tests, steps and arounds not reported")
                    .contains("##teamcity[testStarted nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                            + "captureStandardOutput='false' locationHint='pickleflow://tree.feature:3']")
                    .contains("##teamcity[testFinished nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                            + "duration='1']")
                    .doesNotContain("Given a cart")
                    .doesNotContain("Hooks.open");

        assertThat(report(TeamCityListener.Detail.STEPS, events))
                .as("for an IDE's Gherkin tree, the scenario is a suite, the step its node, the around hidden")
                .contains("##teamcity[testSuiteStarted nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                        + "locationHint='pickleflow://tree.feature:3' metainfo='scenario']")
                .contains("##teamcity[testStarted nodeId='tree.feature:4' parentNodeId='tree.feature:3' "
                        + "name='Given a cart' captureStandardOutput='false' "
                        + "locationHint='pickleflow://tree.feature:4' metainfo='step']")
                .doesNotContain("Hooks.open");

        assertThat(report(TeamCityListener.Detail.AROUNDS, events))
                .as("for an IDE's whole tree, the around wraps the step, named with its kind")
                .contains("##teamcity[testSuiteStarted nodeId='tree.feature:3' parentNodeId='0' name='Cart' "
                        + "locationHint='pickleflow://tree.feature:3' metainfo='scenario']")
                .contains("##teamcity[testSuiteStarted nodeId='tree.feature:3/Hooks.open (around)' "
                        + "parentNodeId='tree.feature:3' name='Hooks.open (around)' metainfo='around']")
                .contains("##teamcity[testStarted nodeId='tree.feature:4' "
                        + "parentNodeId='tree.feature:3/Hooks.open (around)' name='Given a cart' "
                        + "captureStandardOutput='false' locationHint='pickleflow://tree.feature:4' metainfo='step']");
    }

    @Test
    void writesEachMessageInTheFlowOfItsFeatureSoThatFeaturesRunningAtOnceStayApart() throws Exception {
        Around hook = new Around("Hooks.open", Around.Kind.AROUND, Execution::proceed);
        Leaf cartStep = new Leaf(new Descriptor("cart.feature:4", Descriptor.Kind.STEP, "Given a cart", null, null,
                new Location(4, 5), List.of()), List.of(), List.of(), List.of(), lifetime -> { });
        Container cartScenario = new Container(new Descriptor("cart.feature:3", Descriptor.Kind.SCENARIO, "Cart",
                "scenario", null, new Location(3, 3), List.of()), 1, OnChildFailure.STOP, List.of(), List.of(hook),
                List.of(), List.of(cartStep));
        Container cart = new Container(new Descriptor("cart.feature:1", Descriptor.Kind.FEATURE, "Cart", "feature",
                null, new Location(1, 1), List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(cartScenario));
        Leaf payStep = new Leaf(new Descriptor("pay.feature:4", Descriptor.Kind.STEP, "Given a card", null, null,
                new Location(4, 5), List.of()), List.of(), List.of(), List.of(), lifetime -> { });
        Container payScenario = new Container(new Descriptor("pay.feature:3", Descriptor.Kind.SCENARIO, "Pay",
                "scenario", null, new Location(3, 3), List.of()), 1, OnChildFailure.STOP, List.of(), List.of(),
                List.of(), List.of(payStep));
        Container pay = new Container(new Descriptor("pay.feature:1", Descriptor.Kind.FEATURE, "Pay", "feature",
                null, new Location(1, 1), List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(payScenario));
        Around runHook = new Around("Hooks.server", Around.Kind.AROUND, Execution::proceed);
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                2, OnChildFailure.CONTINUE, List.of(), List.of(runHook), List.of(), List.of(cart, pay));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");
        Result passed = new Result(Status.PASSED, null, Duration.ofMillis(1));
        Result failed = new Result(Status.FAILED, new AssertionError("declined"), Duration.ofMillis(1));
        // the two features at once: their events interleave
        List<Event> events = List.of(new Started(run, now), new AroundStarted(run, runHook, now),
                new Started(cart, now), new Started(pay, now),
                new Started(cartScenario, now), new Started(payScenario, now),
                new AroundStarted(cartScenario, hook, now), new Started(payStep, now),
                new Started(cartStep, now), new Completed(payStep, failed, now),
                new Completed(cartStep, passed, now), new Completed(payScenario, failed, now),
                new AroundFinished(cartScenario, hook, passed, now), new Completed(cartScenario, passed, now),
                new Completed(pay, failed, now), new Completed(cart, passed, now),
                new AroundFinished(run, runHook, passed, now),
                new Completed(run, new Result(Status.FAILED, new AssertionError("run"), Duration.ZERO), now));

        for (TeamCityListener.Detail detail : TeamCityListener.Detail.values()) {
            List<String> messages = report(detail, events).lines().filter(line -> line.startsWith("##teamcity["))
                    .toList();
            assertThat(messages).as("detail: %s", detail).isNotEmpty().allSatisfy(message -> {
                if (message.contains("nodeId='cart.feature")) {
                    assertThat(message).endsWith(" flowId='cart.feature:1']");
                } else if (message.contains("nodeId='pay.feature")) {
                    assertThat(message).endsWith(" flowId='pay.feature:1']");
                } else {
                    assertThat(message).as("the run's own, in the main flow").doesNotContain("flowId=");
                }
            });
            assertThat(messages).as("detail: %s", detail)
                    .anyMatch(message -> message.startsWith("##teamcity[testFailed nodeId='pay.feature:"));
        }
        assertThat(report(TeamCityListener.Detail.AROUNDS, events)).as("the run's around, in the main flow")
                .contains("##teamcity[testSuiteStarted nodeId='0/Hooks.server (around)' parentNodeId='0' "
                        + "name='Hooks.server (around)' metainfo='around']");
    }

    /** What was written, without the flows of its messages, which only the flows' test pins. */
    private static String withoutFlows(ByteArrayOutputStream buffer) {
        return buffer.toString(StandardCharsets.UTF_8).replaceAll(" flowId='(?:\\|.|[^'|])*+'", "");
    }

    /** What the listener writes of {@code events}, as a tree or not. */
    private static String report(TeamCityListener.Detail detail, List<Event> events) throws Exception {
        StringBuilder out = new StringBuilder();
        try (Sessions.Report session = Sessions.teamCity(out, detail)) {
            events.forEach(session::on);
        }
        return out.toString();
    }

    private static Leaf scenario(String id, String name, int line) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null,
                new Location(line, 3), List.of()), List.of(), List.of(), List.of(), lifetime -> {});
    }

    @Test
    void doesNotEmitTestIgnoredBeforeUnstartedParentSuiteStarts() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Sessions.Report session = Sessions.teamCity(new PrintStream(buffer, true, StandardCharsets.UTF_8));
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

        session.on(new Started(run, now));
        session.on(new Started(feature, now));
        session.on(new Completed(skipped, new Result(Status.SKIPPED, null, Duration.ZERO), now));
        session.on(new Completed(rule,
                new Result(Status.FAILED, new AssertionError("rule-boom"), Duration.ZERO), now));
        session.on(new Completed(feature,
                new Result(Status.FAILED, new AssertionError("feature-boom"), Duration.ZERO), now));
        session.on(new Completed(run,
                new Result(Status.FAILED, new AssertionError("run-boom"), Duration.ZERO), now));

        String output = withoutFlows(buffer);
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
