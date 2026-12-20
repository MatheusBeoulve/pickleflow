package io.pickleflow.it.standalone;

import io.pickleflow.reporting.events.EventsReporter;
import io.pickleflow.reporting.teamcity.TeamCityReporter;
import io.pickleflow.runner.core.PickleFlowMain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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

            PrintStream originalOut = System.out;
            ByteArrayOutputStream teamCityOut = new ByteArrayOutputStream();
            ByteArrayOutputStream runOut = new ByteArrayOutputStream();
            ByteArrayOutputStream runErr = new ByteArrayOutputStream();
            int runExit;
            try (PrintStream capture = new PrintStream(teamCityOut, true, StandardCharsets.UTF_8)) {
                System.setOut(capture);
                runExit = PickleFlowMain.run(
                        new String[] {
                                "--select", "features/hooks-policies-and-constraints.feature",
                                "--query", "@smoke",
                                "--parallelism", "2",
                                "--set", "pickleflow.reporting.console.enabled=false",
                                "--set", "pickleflow.reporting.junit-xml.enabled=false",
                                "--set", TeamCityReporter.ENABLED_KEY + "=true",
                                "--set", EventsReporter.FILE_KEY + "=" + eventsFile
                        },
                        loader,
                        new PrintStream(runOut, true, StandardCharsets.UTF_8),
                        new PrintStream(runErr, true, StandardCharsets.UTF_8));
            } finally {
                System.setOut(originalOut);
            }
            assertThat(runExit).isZero();
            assertThat(runErr.toString(StandardCharsets.UTF_8)).isEmpty();

            String tcOutput = teamCityOut.toString(StandardCharsets.UTF_8);
            assertThat(tcOutput)
                    .contains("##teamcity[testSuiteStarted")
                    .contains("Hooks Policies And Constraints")
                    .contains("locationHint='pickleflow://features/hooks-policies-and-constraints.feature")
                    .contains("##teamcity[testStarted")
                    .contains("##teamcity[testFinished")
                    .contains("##teamcity[testSuiteFinished")
                    .doesNotContain("##teamcity[testFailed");

            List<String> eventLines = Files.readAllLines(eventsFile, StandardCharsets.UTF_8);
            assertThat(eventLines).isNotEmpty();
            assertThat(eventLines.get(0)).contains("\"type\":\"started\"", "\"kind\":\"RUN\"");
            assertThat(eventLines).anySatisfy(line ->
                    assertThat(line).contains("\"type\":\"completed\"", "\"kind\":\"SCENARIO\"", "\"status\":\"PASSED\""));
            assertThat(eventLines.get(eventLines.size() - 1))
                    .contains("\"type\":\"completed\"", "\"kind\":\"RUN\"", "\"status\":\"PASSED\"");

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
}
