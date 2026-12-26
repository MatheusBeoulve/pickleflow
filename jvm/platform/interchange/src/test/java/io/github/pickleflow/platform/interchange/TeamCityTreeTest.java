package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.reporting.TeamCityListener;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TeamCityTreeTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private final Sessions.Report session = Sessions.teamCityTree(
            new PrintStream(buffer, true, StandardCharsets.UTF_8));

    @Test
    void mirrorsTheTreeWithScenariosAsSuitesStepsAsTestsAndAroundsWrappingWhatTheyRun() {
        Around seed = new Around("@Seeded", Around.Kind.CONFIGURER, Execution::proceed);
        Around open = new Around("Hooks.open", Around.Kind.AROUND, Execution::proceed);
        Leaf ok = step("features/cart.feature:4", "Given ok", 4);
        Leaf breaks = step("features/cart.feature:7", "When it breaks", 7);
        Leaf never = step("features/cart.feature:8", "Then never", 8);
        Leaf later = step("features/cart.feature:11", "Given later", 11);
        Container pass = scenario("features/cart.feature:3", "Pass [1]", 3, List.of(open), ok);
        Container fail = scenario("features/cart.feature:6", "Fail 'x'", 6, List.of(), breaks, never);
        Container pending = scenario("features/cart.feature:10", "Pending", 10, List.of(), later);
        Container feature = feature("features/cart.feature:1", "Cart", List.of(seed), pass, fail, pending);
        Container run = run(List.of(), feature);
        AssertionError boom = new AssertionError("boom|bad");
        PendingException wip = new PendingException("wip");

        on(new Started(run, NOW), new Started(feature, NOW), new AroundStarted(feature, seed, NOW),
                new Started(pass, NOW), new AroundStarted(pass, open, NOW),
                new Started(ok, NOW), new Completed(ok, passed(2), NOW),
                new AroundFinished(pass, open, passed(3), NOW), new Completed(pass, passed(3), NOW),
                new Started(fail, NOW),
                new Started(breaks, NOW), new Completed(breaks, failed(boom, 1), NOW),
                new Completed(never, skipped(), NOW),
                new Completed(fail, failed(boom, 2), NOW),
                new Started(pending, NOW),
                new Started(later, NOW), new Completed(later, pending(wip), NOW),
                new Completed(pending, pending(wip), NOW),
                new AroundFinished(feature, seed, passed(9), NOW),
                new Completed(feature, failed(boom, 9), NOW),
                new Completed(run, failed(boom, 10), NOW));

        String cart = "features/cart.feature:";
        String seedId = cart + "1/@Seeded (configurer)";
        String openId = cart + "3/Hooks.open (around)";
        assertThat(messages()).containsExactly(
                "##teamcity[testSuiteStarted nodeId='" + cart + "1' parentNodeId='0' name='Cart' "
                        + "locationHint='pickleflow://" + cart + "1' metainfo='feature']",
                "##teamcity[testSuiteStarted nodeId='" + seedId + "' parentNodeId='" + cart + "1' "
                        + "name='@Seeded (configurer)' metainfo='configurer']",
                "##teamcity[testSuiteStarted nodeId='" + cart + "3' parentNodeId='" + seedId + "' name='Pass |[1|]' "
                        + "locationHint='pickleflow://" + cart + "3' metainfo='scenario']",
                "##teamcity[testSuiteStarted nodeId='" + openId + "' parentNodeId='" + cart + "3' "
                        + "name='Hooks.open (around)' metainfo='around']",
                "##teamcity[testStarted nodeId='" + cart + "4' parentNodeId='" + openId + "' name='Given ok' "
                        + "captureStandardOutput='false' locationHint='pickleflow://" + cart + "4' metainfo='step']",
                "##teamcity[testFinished nodeId='" + cart + "4' parentNodeId='" + openId + "' name='Given ok' "
                        + "duration='2']",
                "##teamcity[testSuiteFinished nodeId='" + openId + "' parentNodeId='" + cart + "3' "
                        + "name='Hooks.open (around)' duration='3']",
                "##teamcity[testSuiteFinished nodeId='" + cart + "3' parentNodeId='" + seedId + "' name='Pass |[1|]' "
                        + "duration='3']",
                "##teamcity[testSuiteStarted nodeId='" + cart + "6' parentNodeId='" + seedId + "' name='Fail |'x|'' "
                        + "locationHint='pickleflow://" + cart + "6' metainfo='scenario']",
                "##teamcity[testStarted nodeId='" + cart + "7' parentNodeId='" + cart + "6' name='When it breaks' "
                        + "captureStandardOutput='false' locationHint='pickleflow://" + cart + "7' metainfo='step']",
                "##teamcity[testFailed nodeId='" + cart + "7' parentNodeId='" + cart + "6' name='When it breaks' "
                        + "message='boom||bad' duration='1']",
                "##teamcity[testFinished nodeId='" + cart + "7' parentNodeId='" + cart + "6' name='When it breaks' "
                        + "duration='1']",
                "##teamcity[testStarted nodeId='" + cart + "8' parentNodeId='" + cart + "6' name='Then never' "
                        + "captureStandardOutput='false' locationHint='pickleflow://" + cart + "8' metainfo='step']",
                "##teamcity[testIgnored nodeId='" + cart + "8' parentNodeId='" + cart + "6' name='Then never' "
                        + "message='Skipped']",
                "##teamcity[testFinished nodeId='" + cart + "8' parentNodeId='" + cart + "6' name='Then never' "
                        + "duration='0']",
                "##teamcity[testSuiteFinished nodeId='" + cart + "6' parentNodeId='" + seedId + "' name='Fail |'x|'' "
                        + "duration='2']",
                "##teamcity[testSuiteStarted nodeId='" + cart + "10' parentNodeId='" + seedId + "' name='Pending' "
                        + "locationHint='pickleflow://" + cart + "10' metainfo='scenario']",
                "##teamcity[testStarted nodeId='" + cart + "11' parentNodeId='" + cart + "10' name='Given later' "
                        + "captureStandardOutput='false' locationHint='pickleflow://" + cart + "11' metainfo='step']",
                "##teamcity[testIgnored nodeId='" + cart + "11' parentNodeId='" + cart + "10' name='Given later' "
                        + "message='wip']",
                "##teamcity[testFinished nodeId='" + cart + "11' parentNodeId='" + cart + "10' name='Given later' "
                        + "duration='1']",
                "##teamcity[testSuiteFinished nodeId='" + cart + "10' parentNodeId='" + seedId + "' name='Pending' "
                        + "duration='1']",
                "##teamcity[testSuiteFinished nodeId='" + seedId + "' parentNodeId='" + cart + "1' "
                        + "name='@Seeded (configurer)' duration='9']",
                "##teamcity[testSuiteFinished nodeId='" + cart + "1' parentNodeId='0' name='Cart' duration='9']");
    }

    @Test
    void showsARetriedAttemptsFailureAsItsOutputAndTheNextAttemptUnderItsOwnSuite() {
        Leaf flaky = step("retry.feature:4", "Given a flaky service", 4);
        Container scenario = retriable("retry.feature:3", "Flaky", 3, flaky);
        Container run = run(List.of(), scenario);

        on(new Started(run, NOW), new Started(scenario, NOW),
                new Started(flaky, NOW), new Completed(flaky, failed(new AssertionError("flaked"), 1), NOW),
                new Started(scenario, NOW),
                new Started(flaky, NOW), new Completed(flaky, passed(1), NOW),
                new Completed(scenario, passed(2), NOW),
                new Completed(run, passed(2), NOW));

        assertThat(messages())
                .as("the retried attempt's step finishes as if it passed, its failure its error output, so the "
                        + "scenario is as its last attempt")
                .filteredOn(line -> !line.startsWith("##teamcity[testStdErr"))
                .containsExactly(
                "##teamcity[testSuiteStarted nodeId='retry.feature:3' parentNodeId='0' name='Flaky' "
                        + "locationHint='pickleflow://retry.feature:3' metainfo='scenario']",
                "##teamcity[testStarted nodeId='retry.feature:4' parentNodeId='retry.feature:3' "
                        + "name='Given a flaky service' captureStandardOutput='false' "
                        + "locationHint='pickleflow://retry.feature:4' metainfo='step']",
                "##teamcity[testFinished nodeId='retry.feature:4' parentNodeId='retry.feature:3' "
                        + "name='Given a flaky service' duration='1']",
                "##teamcity[testSuiteStarted nodeId='retry.feature:3#attempt2' parentNodeId='retry.feature:3' "
                        + "name='Attempt 2' metainfo='attempt']",
                "##teamcity[testStarted nodeId='retry.feature:4#2' parentNodeId='retry.feature:3#attempt2' "
                        + "name='Given a flaky service' captureStandardOutput='false' "
                        + "locationHint='pickleflow://retry.feature:4' metainfo='step']",
                "##teamcity[testFinished nodeId='retry.feature:4#2' parentNodeId='retry.feature:3#attempt2' "
                        + "name='Given a flaky service' duration='1']",
                "##teamcity[testSuiteFinished nodeId='retry.feature:3#attempt2' parentNodeId='retry.feature:3' "
                        + "name='Attempt 2']",
                "##teamcity[testSuiteFinished nodeId='retry.feature:3' parentNodeId='0' name='Flaky' duration='2']");
        assertThat(messages())
                .filteredOn(line -> line.startsWith("##teamcity[testStdErr"))
                .singleElement().asString()
                .startsWith("##teamcity[testStdErr nodeId='retry.feature:4' "
                        + "out='Retried after: flaked|njava.lang.AssertionError: flaked|n");
        assertThat(messages()).noneMatch(line -> line.startsWith("##teamcity[testIgnored"));
    }

    @Test
    void failsTheLastAttemptWhenRetriesRunOut() {
        Leaf flaky = step("retry.feature:4", "Given a flaky service", 4);
        Container scenario = retriable("retry.feature:3", "Flaky", 3, flaky);
        AssertionError again = new AssertionError("flaked again");

        on(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                new Started(flaky, NOW), new Completed(flaky, failed(new AssertionError("flaked"), 1), NOW),
                new Started(scenario, NOW),
                new Started(flaky, NOW), new Completed(flaky, failed(again, 1), NOW),
                new Completed(scenario, failed(again, 2), NOW));

        assertThat(messages())
                .anyMatch(line -> line.startsWith("##teamcity[testStdErr nodeId='retry.feature:4' "
                        + "out='Retried after: flaked|n"))
                .contains("##teamcity[testFailed nodeId='retry.feature:4#2' parentNodeId='retry.feature:3#attempt2' "
                        + "name='Given a flaky service' message='flaked again' duration='1']")
                .filteredOn(line -> line.startsWith("##teamcity[testFailed"))
                .as("the scenario fails through its last attempt's step only")
                .hasSize(1);
    }

    @Test
    void startsAScenarioSkippedBeforeItStartedWithItsSuitesBeforeItsSteps() {
        Leaf given = step("skip.feature:4", "Given a cart", 4);
        Container scenario = scenario("skip.feature:3", "Skipped", 3, List.of(), given);
        Container rule = new Container(new Descriptor("skip.feature:2", Descriptor.Kind.RULE, "Rule", "rule", null,
                new Location(2, 3), List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(scenario));
        Container feature = feature("skip.feature:1", "Skip", List.of(), rule);

        on(new Started(run(List.of(), feature), NOW),
                new Completed(given, skipped(), NOW),
                new Completed(scenario, skipped(), NOW),
                new Completed(rule, skipped(), NOW),
                new Completed(feature, skipped(), NOW));

        assertThat(messages()).containsExactly(
                "##teamcity[testSuiteStarted nodeId='skip.feature:1' parentNodeId='0' name='Skip' "
                        + "locationHint='pickleflow://skip.feature:1' metainfo='feature']",
                "##teamcity[testSuiteStarted nodeId='skip.feature:2' parentNodeId='skip.feature:1' name='Rule' "
                        + "locationHint='pickleflow://skip.feature:2' metainfo='rule']",
                "##teamcity[testSuiteStarted nodeId='skip.feature:3' parentNodeId='skip.feature:2' name='Skipped' "
                        + "locationHint='pickleflow://skip.feature:3' metainfo='scenario']",
                "##teamcity[testStarted nodeId='skip.feature:4' parentNodeId='skip.feature:3' name='Given a cart' "
                        + "captureStandardOutput='false' locationHint='pickleflow://skip.feature:4' metainfo='step']",
                "##teamcity[testIgnored nodeId='skip.feature:4' parentNodeId='skip.feature:3' name='Given a cart' "
                        + "message='Skipped']",
                "##teamcity[testFinished nodeId='skip.feature:4' parentNodeId='skip.feature:3' name='Given a cart' "
                        + "duration='0']",
                "##teamcity[testSuiteFinished nodeId='skip.feature:3' parentNodeId='skip.feature:2' name='Skipped' "
                        + "duration='0']",
                "##teamcity[testSuiteFinished nodeId='skip.feature:2' parentNodeId='skip.feature:1' name='Rule' "
                        + "duration='0']",
                "##teamcity[testSuiteFinished nodeId='skip.feature:1' parentNodeId='0' name='Skip' duration='0']");
    }

    @Test
    void failsAnAroundOnItsOwnSuiteWithoutADurationIntelliJRefuses() {
        Around close = new Around("Hooks.close", Around.Kind.AROUND, Execution::proceed);
        Leaf given = step("hook.feature:4", "Given a cart", 4);
        Container scenario = scenario("hook.feature:3", "Hook", 3, List.of(close), given);
        IllegalStateException broke = new IllegalStateException("hook broke");

        on(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                new AroundStarted(scenario, close, NOW),
                new Started(given, NOW), new Completed(given, passed(1), NOW),
                new AroundFinished(scenario, close, failed(broke, 2), NOW),
                new Completed(scenario, failed(broke, 2), NOW));

        String around = "hook.feature:3/Hooks.close (around)";
        assertThat(messages()).containsSubsequence(
                "##teamcity[testFinished nodeId='hook.feature:4' parentNodeId='" + around + "' name='Given a cart' "
                        + "duration='1']",
                "##teamcity[testFailed nodeId='" + around + "' parentNodeId='hook.feature:3' "
                        + "name='Hooks.close (around)' message='hook broke']",
                "##teamcity[testSuiteFinished nodeId='" + around + "' parentNodeId='hook.feature:3' "
                        + "name='Hooks.close (around)' duration='2']",
                "##teamcity[testSuiteFinished nodeId='hook.feature:3' parentNodeId='0' name='Hook' duration='2']")
                .filteredOn(line -> line.startsWith("##teamcity[testFailed"))
                .as("the scenario's failure is the around's, already reported")
                .hasSize(1);
    }

    @Test
    void failsTheNodeAHiddenAroundWrapsWithWhatFailedInIt() throws Exception {
        Around mock = new Around("@Mock", Around.Kind.CONFIGURER, Execution::proceed);
        Leaf given = step("hook.feature:4", "Given a cart", 4);
        Container scenario = scenario("hook.feature:3", "Hook", 3, List.of(mock), given);
        IllegalStateException broke = new IllegalStateException("mock broke");
        StringBuilder out = new StringBuilder();

        try (Sessions.Report steps = Sessions.teamCity(out, TeamCityListener.Detail.STEPS)) {
            List.of(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                    new AroundStarted(scenario, mock, NOW),
                    new Started(given, NOW), new Completed(given, passed(1), NOW),
                    new AroundFinished(scenario, mock, failed(broke, 2), NOW),
                    new Completed(scenario, failed(broke, 2), NOW)).forEach(steps::on);
        }

        assertThat(out.toString().lines().filter(line -> line.startsWith("##teamcity[")))
                .map(line -> line.replaceAll(" (?:details|flowId)='(?:\\|.|[^'|])*+'", ""))
                .containsExactly(
                        "##teamcity[testSuiteStarted nodeId='hook.feature:3' parentNodeId='0' name='Hook' "
                                + "locationHint='pickleflow://hook.feature:3' metainfo='scenario']",
                        "##teamcity[testStarted nodeId='hook.feature:4' parentNodeId='hook.feature:3' "
                                + "name='Given a cart' captureStandardOutput='false' "
                                + "locationHint='pickleflow://hook.feature:4' metainfo='step']",
                        "##teamcity[testFinished nodeId='hook.feature:4' parentNodeId='hook.feature:3' "
                                + "name='Given a cart' duration='1']",
                        "##teamcity[testFailed nodeId='hook.feature:3' parentNodeId='0' name='Hook' "
                                + "message='mock broke']",
                        "##teamcity[testSuiteFinished nodeId='hook.feature:3' parentNodeId='0' name='Hook' "
                                + "duration='2']");
    }

    @Test
    void putsWhatARunAroundWrapsUnderIt() {
        Around start = new Around("ServerHooks.start", Around.Kind.AROUND, Execution::proceed);
        Leaf given = step("run.feature:4", "Given a server", 4);
        Container scenario = scenario("run.feature:3", "Served", 3, List.of(), given);
        Container run = run(List.of(start), scenario);

        on(new Started(run, NOW), new AroundStarted(run, start, NOW),
                new Started(scenario, NOW), new Started(given, NOW), new Completed(given, passed(1), NOW),
                new Completed(scenario, passed(1), NOW),
                new AroundFinished(run, start, passed(5), NOW), new Completed(run, passed(5), NOW));

        String server = "0/ServerHooks.start (around)";
        assertThat(messages()).containsExactly(
                "##teamcity[testSuiteStarted nodeId='" + server + "' parentNodeId='0' "
                        + "name='ServerHooks.start (around)' metainfo='around']",
                "##teamcity[testSuiteStarted nodeId='run.feature:3' parentNodeId='" + server + "' name='Served' "
                        + "locationHint='pickleflow://run.feature:3' metainfo='scenario']",
                "##teamcity[testStarted nodeId='run.feature:4' parentNodeId='run.feature:3' name='Given a server' "
                        + "captureStandardOutput='false' locationHint='pickleflow://run.feature:4' metainfo='step']",
                "##teamcity[testFinished nodeId='run.feature:4' parentNodeId='run.feature:3' name='Given a server' "
                        + "duration='1']",
                "##teamcity[testSuiteFinished nodeId='run.feature:3' parentNodeId='" + server + "' "
                        + "name='Served' duration='1']",
                "##teamcity[testSuiteFinished nodeId='" + server + "' parentNodeId='0' "
                        + "name='ServerHooks.start (around)' duration='5']");
    }

    @Test
    void reportsAStepFailureAtOnceWhenNoPolicyCanRetryTheScenario() {
        Leaf breaks = step("live.feature:4", "When it breaks", 4);
        Container scenario = scenario("live.feature:3", "Live", 3, List.of(), breaks);

        on(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                new Started(breaks, NOW), new Completed(breaks, failed(new AssertionError("boom"), 1), NOW));

        assertThat(messages()).as("red while the scenario still runs its teardown").containsSubsequence(
                "##teamcity[testFailed nodeId='live.feature:4' parentNodeId='live.feature:3' name='When it breaks' "
                        + "message='boom' duration='1']",
                "##teamcity[testFinished nodeId='live.feature:4' parentNodeId='live.feature:3' name='When it breaks' "
                        + "duration='1']");
    }

    @Test
    void writesWhatWasLoggedOrAttachedInANodeAsItsOutput() {
        Leaf pays = step("pay.feature:4", "When it pays", 4);
        Container scenario = scenario("pay.feature:3", "Pay", 3, List.of(), pays);

        on(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                new Published(scenario, Published.LOG, Map.of(), new Content("text/plain", new Content.Text("paid")),
                        NOW),
                new Published(scenario, "com.acme.unknown", Map.of(), null, NOW));

        assertThat(messages()).contains(
                "##teamcity[testStdOut nodeId='pay.feature:3' out='paid|n']")
                .noneMatch(line -> line.contains("unknown"));
    }

    @Test
    void writesAttachmentsLeftOutForTheirSizeByNameMediaTypeAndSize() {
        Container scenario = scenario("pay.feature:3", "Pay", 3, List.of(), step("pay.feature:4", "When it pays", 4));
        try (PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
             TeamCityListener listener = new TeamCityListener(out, TeamCityListener.Detail.AROUNDS)) {
            InterchangeEvents capped = new InterchangeEvents(listener::on, 2);

            capped.on(new Started(run(List.of(), scenario), NOW));
            capped.on(new Started(scenario, NOW));
            capped.on(new Published(scenario, Published.ATTACHMENT, Map.of("name", new Value.Text("receipt")),
                    new Content("application/pdf", new Content.Binary(new byte[] {1, 2, 3})), NOW));
        }

        assertThat(messages()).contains("##teamcity[testStdOut nodeId='pay.feature:3' "
                + "out='|[attachment receipt (application/pdf, 3 bytes, left out for its size)|]|n']");
    }

    @Test
    void holdsAStepFailureWhileAPolicyMayStillRetryTheScenario() {
        Leaf breaks = step("live.feature:4", "When it breaks", 4);
        Container scenario = retriable("live.feature:3", "Live", 3, breaks);

        on(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                new Started(breaks, NOW), new Completed(breaks, failed(new AssertionError("boom"), 1), NOW));

        assertThat(messages()).as("failed or ignored is known once the policy retries or gives up")
                .noneMatch(line -> line.startsWith("##teamcity[testFailed")
                        || line.startsWith("##teamcity[testIgnored")
                        || line.startsWith("##teamcity[testFinished"));
    }

    @Test
    void reportsCleanupFailuresOnTheirNodesInTheTreeNotTheConsole() {
        Leaf boom = step("features/hooks.feature:5", "When it booms", 5);
        Container scenario = scenario("features/hooks.feature:4", "Boom", 4, List.of(), boom);
        Container feature = feature("features/hooks.feature:1", "Hooks", List.of(), scenario);
        Container run = run(List.of(), feature);
        AssertionError stepError = new AssertionError("scenario broke");

        on(new Started(run, NOW), new Started(feature, NOW), new Started(scenario, NOW),
                new Started(boom, NOW), new Completed(boom, failed(stepError, 2), NOW));
        // the engine adds what fails closing a node's lifetime to the failure it already ended with
        stepError.addSuppressed(new IllegalStateException("scenario close broke"));
        on(new Completed(scenario, failed(stepError, 2), NOW));
        stepError.addSuppressed(new IllegalStateException("feature close broke"));
        on(new Completed(feature, failed(stepError, 3), NOW),
                new Completed(run, failed(new AssertionError("1 node failed", stepError), 4), NOW));

        assertThat(messages())
                .contains("##teamcity[testFailed nodeId='features/hooks.feature:4' parentNodeId='features/hooks.feature:1' "
                        + "name='Boom' message='scenario close broke']")
                .contains("##teamcity[testFailed nodeId='features/hooks.feature:1' parentNodeId='0' name='Hooks' "
                        + "message='feature close broke']")
                .noneMatch(line -> line.startsWith("##teamcity[message"));
    }

    @Test
    void combinesANodesOwnFailureAndItsCleanupFailuresInOneFailureOfTheNode() {
        Leaf given = step("own.feature:4", "Given a cart", 4);
        Container scenario = scenario("own.feature:3", "Own", 3, List.of(), given);
        IllegalStateException hook = new IllegalStateException("hook broke");
        hook.addSuppressed(new IllegalStateException("close broke"));

        on(new Started(run(List.of(), scenario), NOW), new Started(scenario, NOW),
                new Started(given, NOW), new Completed(given, passed(1), NOW),
                new Completed(scenario, failed(hook, 2), NOW));

        assertThat(messages())
                .noneMatch(line -> line.startsWith("##teamcity[message"))
                .filteredOn(line -> line.startsWith("##teamcity[testFailed"))
                .containsExactly("##teamcity[testFailed nodeId='own.feature:3' parentNodeId='0' name='Own' "
                        + "message='hook broke']");
        assertThat(buffer.toString(StandardCharsets.UTF_8)).as("the cleanup failure in the node's details")
                .contains("details='java.lang.IllegalStateException: hook broke")
                .contains("java.lang.IllegalStateException: close broke");
    }

    @Test
    void failsAFeatureOnItsSuiteAndReportsCloseFailuresWithoutDuplicatingStepFailures() {
        Leaf boom = step("features/hooks.feature:5", "When it booms", 5);
        Container scenario = scenario("features/hooks.feature:4", "Boom", 4, List.of(), boom);
        Container feature = feature("features/hooks.feature:1", "Hooks", List.of(), scenario);
        Container run = run(List.of(), feature);
        AssertionError testError = new AssertionError("scenario broke");
        IllegalStateException featureHookError = new IllegalStateException("feature teardown broke");
        AssertionError runWrapper = new AssertionError("1 node failed", testError);
        runWrapper.addSuppressed(new IllegalStateException("close broke"));

        on(new Started(run, NOW), new Started(feature, NOW), new Started(scenario, NOW),
                new Started(boom, NOW), new Completed(boom, failed(testError, 2), NOW),
                new Completed(scenario, failed(testError, 2), NOW),
                new Completed(feature, failed(featureHookError, 3), NOW),
                new Completed(run, failed(runWrapper, 4), NOW));

        assertThat(messages())
                .contains("##teamcity[testFailed nodeId='features/hooks.feature:1' parentNodeId='0' name='Hooks' "
                        + "message='feature teardown broke']")
                .contains("##teamcity[message nodeId='0' text='close broke' status='ERROR']")
                .noneMatch(line -> line.contains("1 node failed"))
                .filteredOn(line -> line.contains("scenario broke"))
                .hasSize(1);
    }

    @Test
    void reportsRunFailureOnlyWhenNotCausedByAlreadyReportedTest() {
        Container emptyRun = run(List.of());
        on(new Started(emptyRun, NOW),
                new Completed(emptyRun, failed(new IllegalStateException("run hook boom"), 0), NOW));
        assertThat(messages()).containsExactly("##teamcity[message nodeId='0' text='run hook boom' status='ERROR']");

        ByteArrayOutputStream other = new ByteArrayOutputStream();
        Sessions.Report withFailedTest = Sessions.teamCityTree(new PrintStream(other, true, StandardCharsets.UTF_8));
        Leaf failing = step("f.feature:2", "Given it fails", 2);
        AssertionError childBoom = new AssertionError("boom");
        Container runWithFailing = run(List.of(), failing);
        withFailedTest.on(new Completed(failing, failed(childBoom, 0), NOW));
        withFailedTest.on(new Completed(runWithFailing,
                failed(new AssertionError("1 node failed", childBoom), 0), NOW));
        assertThat(other.toString(StandardCharsets.UTF_8)).doesNotContain("1 node failed");
    }

    @Test
    void handlesBrokenFeaturesMissingMessagesAndRepeatedSuppressedFailures() {
        Leaf nullMessage = step("features/r.feature:4", "Given null", 4);
        Leaf blankMessage = step("features/r.feature:5", "Given blank", 5);
        Leaf pendingDefault = step("features/r.feature:6", "Given later", 6);
        Container scenario = new Container(new Descriptor("features/r.feature:3", Descriptor.Kind.SCENARIO, "",
                "scenario", null, new Location(3, 3), List.of()), 1, OnChildFailure.CONTINUE, List.of(), List.of(),
                List.of(), List.of(nullMessage, blankMessage, pendingDefault));
        Leaf broken = new Leaf(new Descriptor("features/broken.feature:1", Descriptor.Kind.FEATURE, "Broken",
                "feature", null, new Location(1, 1), List.of()), List.of(), List.of(), List.of(), lifetime -> { });
        Container run = run(List.of(), scenario, broken);
        AssertionError runError = new AssertionError("run");
        runError.addSuppressed(new IllegalStateException("shared close"));

        on(new Started(run, NOW), new Started(scenario, NOW),
                new Completed(nullMessage, failed(new AssertionError(), 0), NOW),
                new Completed(blankMessage, failed(new RuntimeException("   "), 0), NOW),
                new Completed(pendingDefault, pending(new PendingException()), NOW),
                new Completed(scenario, failed(new AssertionError("steps failed"), 0), NOW),
                new Completed(broken, failed(new IllegalStateException("parse"), 2), NOW),
                new Completed(run, failed(runError, 10), NOW),
                new Completed(run, failed(runError, 10), NOW));

        assertThat(messages())
                .contains("##teamcity[testSuiteStarted nodeId='features/r.feature:3' parentNodeId='0' "
                        + "name='features/r.feature:3' locationHint='pickleflow://features/r.feature:3' "
                        + "metainfo='scenario']")
                .contains("##teamcity[testFailed nodeId='features/r.feature:4' parentNodeId='features/r.feature:3' "
                        + "name='Given null' message='java.lang.AssertionError' duration='0']")
                .contains("##teamcity[testFailed nodeId='features/r.feature:5' parentNodeId='features/r.feature:3' "
                        + "name='Given blank' message='java.lang.RuntimeException' duration='0']")
                .contains("##teamcity[testIgnored nodeId='features/r.feature:6' parentNodeId='features/r.feature:3' "
                        + "name='Given later' message='not implemented yet']")
                .contains("##teamcity[testFailed nodeId='features/r.feature:3' parentNodeId='0' "
                        + "name='features/r.feature:3' message='steps failed']")
                .contains("##teamcity[testStarted nodeId='features/broken.feature:1' parentNodeId='0' name='Broken' "
                        + "captureStandardOutput='false' locationHint='pickleflow://features/broken.feature:1' "
                        + "metainfo='feature']")
                .contains("##teamcity[testFailed nodeId='features/broken.feature:1' parentNodeId='0' name='Broken' "
                        + "message='parse' duration='2']")
                .filteredOn(line -> line.contains("shared close"))
                .hasSize(1);
    }

    private void on(Event... events) {
        for (Event event : events) {
            session.on(event);
        }
    }

    /** The service messages written, their stack traces and flows left out: {@link TeamCityListenerTest} has flows. */
    private List<String> messages() {
        return buffer.toString(StandardCharsets.UTF_8).lines()
                .filter(line -> line.startsWith("##teamcity["))
                .map(line -> line.replaceAll(" (?:details|errorDetails|flowId)='(?:\\|.|[^'|])*+'", ""))
                .toList();
    }

    private static Result passed(long millis) {
        return new Result(Status.PASSED, null, Duration.ofMillis(millis));
    }

    private static Result failed(Throwable failure, long millis) {
        return new Result(Status.FAILED, failure, Duration.ofMillis(millis));
    }

    private static Result pending(PendingException pending) {
        return new Result(Status.PENDING, pending, Duration.ofMillis(1));
    }

    private static Result skipped() {
        return new Result(Status.SKIPPED, null, Duration.ZERO);
    }

    private static Leaf step(String id, String name, int line) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.STEP, name, null, null, new Location(line, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> { });
    }

    /** A scenario a policy wraps, such as a retry, which may run it again. */
    private static Container retriable(String id, String name, int line, Node... steps) {
        Policy retry = new Policy("@Retry", Map.of(Policy.RERUNS, new Value.Flag(true)), Execution::proceed);
        return new Container(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null,
                new Location(line, 3), List.of()), 1, OnChildFailure.STOP, List.of(retry), List.of(), List.of(),
                List.of(steps));
    }

    private static Container scenario(String id, String name, int line, List<Around> arounds, Node... steps) {
        return new Container(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null,
                new Location(line, 3), List.of()), 1, OnChildFailure.STOP, List.of(), arounds, List.of(),
                List.of(steps));
    }

    private static Container feature(String id, String name, List<Around> arounds, Node... children) {
        return new Container(new Descriptor(id, Descriptor.Kind.FEATURE, name, "feature", null, new Location(1, 1),
                List.of()), 0, OnChildFailure.CONTINUE, List.of(), arounds, List.of(), List.of(children));
    }

    private static Container run(List<Around> arounds, Node... children) {
        return new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN,
                List.of()), 0, OnChildFailure.CONTINUE, List.of(), arounds, List.of(), List.of(children));
    }
}
