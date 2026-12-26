package io.github.pickleflow.it.standalone;

import io.github.pickleflow.runner.PickleFlowMain;
import io.github.pickleflow.runner.ReportingKeys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowMainReportersIntegrationTest {

    @Test
    void runsRealFixturesThroughPickleFlowMainWithDiscoverySelectQueryTeamCityAndEvents(@TempDir Path tempDir)
            throws Exception {
        Path classesDir = StandaloneSharedFixturesTest.compilePassingFixturesForIntegration(tempDir.resolve("build"));
        Path eventsFile = tempDir.resolve("events/run.ndjson");

        try (URLClassLoader loader = StandaloneSharedFixturesTest.isolatedLoaderForIntegration(classesDir)) {
            ByteArrayOutputStream discoverOut = new ByteArrayOutputStream();
            ByteArrayOutputStream discoverErr = new ByteArrayOutputStream();
            int discoverExit = PickleFlowMain.run(
                    new String[] {"--discover", "--query", "@smoke"},
                    loader,
                    new PrintStream(discoverOut, true, StandardCharsets.UTF_8),
                    new PrintStream(discoverErr, true, StandardCharsets.UTF_8));
            assertThat(discoverExit).isZero();
            assertThat(discoverOut.toString(StandardCharsets.UTF_8))
                    .contains("\"kind\":\"RUN\"", "Retried With Lock", "Concurrent Reader");
            assertThat(discoverErr.toString(StandardCharsets.UTF_8)).isEmpty();

            String tcOutput = runWithTeamCity(loader, "--set", ReportingKeys.EVENTS_FILE_KEY + "=" + eventsFile);
            assertThat(tcOutput)
                    .contains("##teamcity[testSuiteStarted")
                    .contains("Hooks Policies And Constraints")
                    .contains("locationHint='pickleflow://features/hooks-policies-and-constraints.feature")
                    .contains("##teamcity[testStarted")
                    .contains("##teamcity[testFinished")
                    .contains("##teamcity[testSuiteFinished")
                    .doesNotContain("##teamcity[testFailed")
                    .doesNotContain("##teamcity[message");
            assertScenariosAreTheTestsByDefault(tcOutput);
            // the flaky step counts its attempts in a static: a fresh loader retries it again
            try (URLClassLoader ideLoader = StandaloneSharedFixturesTest.isolatedLoaderForIntegration(classesDir)) {
                assertStepsAndAroundsAreNodesOfTheTree(
                        runWithTeamCity(ideLoader, "--set", ReportingKeys.TEAMCITY_DETAIL_KEY + "=arounds"));
            }

            List<String> eventLines = Files.readAllLines(eventsFile, StandardCharsets.UTF_8);
            assertThat(eventLines).isNotEmpty();
            assertThat(eventLines.get(0)).contains("\"event\":\"plan\"", "\"kind\":\"RUN\"", "\"kind\":\"SCENARIO\"");
            assertThat(eventLines).anySatisfy(line ->
                    assertThat(line).contains("\"event\":\"nodeCompleted\"", "\"status\":\"PASSED\""));
            assertThat(eventLines.get(eventLines.size() - 1))
                    .contains("\"event\":\"nodeCompleted\"", "\"node\":\"run\"", "\"status\":\"PASSED\"");

            // Unmatched query inside a valid file selection prints combined message.
            ByteArrayOutputStream emptyOut = new ByteArrayOutputStream();
            ByteArrayOutputStream emptyErr = new ByteArrayOutputStream();
            int emptyExit = PickleFlowMain.run(
                    new String[] {
                            "--select", "features/hooks-policies-and-constraints.feature",
                            "--query", "@does-not-exist",
                            "--set", "pickleflow.reporting.console.enabled=false"
                    },
                    loader,
                    new PrintStream(emptyOut, true, StandardCharsets.UTF_8),
                    new PrintStream(emptyErr, true, StandardCharsets.UTF_8));
            assertThat(emptyExit).isEqualTo(1);
            assertThat(emptyErr.toString(StandardCharsets.UTF_8))
                    .contains("No PickleFlow scenarios matched selection")
                    .contains("and query (@does-not-exist)");
        }
    }

    /** Runs the hooks fixture with the TeamCity reporter on, plus {@code extraArgs}, and returns what it wrote. */
    private static String runWithTeamCity(URLClassLoader loader, String... extraArgs) {
        List<String> args = new ArrayList<>(List.of(
                "--select", "features/hooks-policies-and-constraints.feature",
                "--query", "@smoke",
                "--parallelism", "2",
                "--set", "pickleflow.reporting.console.enabled=false",
                "--set", "pickleflow.reporting.junit-xml.enabled=false",
                "--set", ReportingKeys.enabledKey(ReportingKeys.TEAMCITY) + "=true"));
        args.addAll(List.of(extraArgs));
        PrintStream originalOut = System.out;
        ByteArrayOutputStream teamCityOut = new ByteArrayOutputStream();
        ByteArrayOutputStream runOut = new ByteArrayOutputStream();
        ByteArrayOutputStream runErr = new ByteArrayOutputStream();
        int runExit;
        try (PrintStream capture = new PrintStream(teamCityOut, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            runExit = PickleFlowMain.run(args.toArray(String[]::new), loader,
                    new PrintStream(runOut, true, StandardCharsets.UTF_8),
                    new PrintStream(runErr, true, StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
        }
        assertThat(runExit).isZero();
        assertThat(runErr.toString(StandardCharsets.UTF_8)).isEmpty();
        return teamCityOut.toString(StandardCharsets.UTF_8);
    }

    /**
     * By default, as on TeamCity CI, scenarios are the tests, each started and finished once though retried, and
     * neither steps nor arounds are reported.
     */
    private static void assertScenariosAreTheTestsByDefault(String tcOutput) {
        List<Message> messages = tcOutput.lines()
                .filter(line -> line.startsWith("##teamcity["))
                .map(Message::parse)
                .toList();
        for (String scenario : List.of("Retried With Lock", "Concurrent Reader")) {
            for (String type : List.of("testStarted", "testFinished")) {
                assertThat(messages)
                        .filteredOn(message -> message.type().equals(type) && scenario.equals(message.get("name")))
                        .as("%s of %s", type, scenario)
                        .hasSize(1);
            }
        }
        assertThat(messages).allSatisfy(message -> assertThat(message.get("name"))
                .doesNotStartWith("Given ")
                .doesNotStartWith("When ")
                .doesNotStartWith("Then ")
                .doesNotStartWith("ShopHooks.")
                .doesNotStartWith("Attempt "));
        assertThat(messages).noneMatch(message -> message.type().equals("testIgnored"));
        assertThat(messages).as("each in the flow of its feature, which runs beside others")
                .filteredOn(message -> !message.get("nodeId").equals("0"))
                .allSatisfy(message -> assertThat(message.get("flowId"))
                        .startsWith("features/hooks-policies-and-constraints.feature"));
    }

    /**
     * With {@link ReportingKeys#TEAMCITY_DETAIL_KEY} {@code arounds}, as an IDE runs it, steps and arounds are nodes of
     * the tree: each node's parent was started before it and everything started finishes; the scenarios' arounds, named
     * after the query selecting them, hold their steps, the rule's and feature's arounds what they wrap, and the
     * retried scenario shows its failed first attempt's failure as that step's error output and its second attempt
     * under {@code Attempt 2}.
     */
    private static void assertStepsAndAroundsAreNodesOfTheTree(String tcOutput) {
        List<Message> messages = tcOutput.lines()
                .filter(line -> line.startsWith("##teamcity["))
                .map(Message::parse)
                .toList();
        Map<String, Message> started = new HashMap<>();
        Set<String> finished = new HashSet<>();
        for (Message message : messages) {
            String id = message.get("nodeId");
            switch (message.type()) {
                case "testSuiteStarted", "testStarted" -> {
                    String parent = message.get("parentNodeId");
                    assertThat(parent.equals("0") || (started.containsKey(parent) && !finished.contains(parent)))
                            .as("parent of %s is open", id).isTrue();
                    assertThat(started.put(id, message)).as("%s starts once", id).isNull();
                }
                case "testSuiteFinished", "testFinished" ->
                        assertThat(finished.add(id) && started.containsKey(id)).as("%s finishes once", id).isTrue();
                default -> { }
            }
        }
        assertThat(finished).containsExactlyInAnyOrderElementsOf(started.keySet());

        Message run = node(started, "ShopHooks.wrapRun (around)", "0");
        Message feature = node(started, "Hooks Policies And Constraints", run.get("nodeId"));
        Message wrapFeature = node(started, "ShopHooks.wrapFeature (around)", feature.get("nodeId"));
        Message rule = node(started, "Protected Catalog Rules", wrapFeature.get("nodeId"));
        Message wrapRule = node(started, "ShopHooks.wrapRule (around)", rule.get("nodeId"));
        Message retried = node(started, "Retried With Lock", wrapRule.get("nodeId"));
        assertThat(retried.get("metainfo")).isEqualTo("scenario");
        assertThat(retried.get("locationHint"))
                .startsWith("pickleflow://features/hooks-policies-and-constraints.feature:");

        Message firstHook = node(started, "@Smoke (around)", retried.get("nodeId"));
        assertThat(firstHook.get("metainfo")).isEqualTo("around");
        Message firstGiven = node(started, "Given a stocked item SKU-1", firstHook.get("nodeId"));
        assertThat(firstGiven.get("metainfo")).isEqualTo("step");
        Message flaked = node(started, "When a flaky inventory check passes after 2 attempts", firstHook.get("nodeId"));
        assertThat(messages).anySatisfy(message -> {
            assertThat(message.type()).isEqualTo("testStdErr");
            assertThat(message.get("nodeId")).isEqualTo(flaked.get("nodeId"));
            assertThat(message.get("out")).startsWith("Retried after: ");
        });
        assertThat(messages).noneMatch(message -> message.type().equals("testIgnored")
                && message.get("nodeId").equals(flaked.get("nodeId")));
        Message attempt = node(started, "Attempt 2", retried.get("nodeId"));
        Message secondHook = node(started, "@Smoke (around)", attempt.get("nodeId"));
        node(started, "Given a stocked item SKU-1", secondHook.get("nodeId"));
        node(started, "When a flaky inventory check passes after 2 attempts", secondHook.get("nodeId"));
        node(started, "Then the order is confirmed", secondHook.get("nodeId"));

        Message reader = node(started, "Concurrent Reader", wrapRule.get("nodeId"));
        Message readerHook = node(started, "@Smoke (around)", reader.get("nodeId"));
        node(started, "Given a stocked item SKU-2", readerHook.get("nodeId"));
        node(started, "Then the order is confirmed", readerHook.get("nodeId"));
    }

    /** The node named {@code name} started under {@code parent}. */
    private static Message node(Map<String, Message> started, String name, String parent) {
        return started.values().stream()
                .filter(message -> name.equals(message.get("name")) && parent.equals(message.get("parentNodeId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no node '" + name + "' under " + parent + " in "
                        + started.values()));
    }

    /** A TeamCity service message: its name and attributes, unescaped. */
    private record Message(String type, Map<String, String> attributes) {

        static Message parse(String line) {
            String body = line.substring("##teamcity[".length(), line.length() - 1);
            int space = body.indexOf(' ');
            String type = space < 0 ? body : body.substring(0, space);
            Map<String, String> attributes = new HashMap<>();
            int at = space;
            while (at >= 0 && at < body.length()) {
                int equals = body.indexOf("='", at);
                if (equals < 0) {
                    break;
                }
                String key = body.substring(at, equals).trim();
                StringBuilder value = new StringBuilder();
                int i = equals + 2;
                for (; i < body.length() && body.charAt(i) != '\''; i++) {
                    char c = body.charAt(i);
                    if (c == '|') {
                        char next = body.charAt(++i);
                        value.append(switch (next) {
                            case 'n' -> '\n';
                            case 'r' -> '\r';
                            default -> next;
                        });
                    } else {
                        value.append(c);
                    }
                }
                attributes.put(key, value.toString());
                at = i + 1;
            }
            return new Message(type, attributes);
        }

        String get(String key) {
            return attributes.getOrDefault(key, "");
        }
    }
}
