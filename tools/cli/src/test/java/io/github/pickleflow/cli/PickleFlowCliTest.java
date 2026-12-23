package io.github.pickleflow.cli;

import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import picocli.CommandLine;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowCliTest {

    @TempDir
    Path workspace;

    @Test
    void printsLanguageAgnosticHelpMessages() {
        for (String[] args : List.of(
                new String[]{"--help"},
                new String[]{"mcp", "--help"},
                new String[]{"validate", "--help"},
                new String[]{"query", "--help"},
                new String[]{"format", "--help"},
                new String[]{"vocabulary", "--help"},
                new String[]{"vocabulary", "show", "--help"},
                new String[]{"vocabulary", "refresh", "--help"},
                new String[]{"vocabulary", "check", "--help"}
        )) {
            StringWriter out = new StringWriter();
            StringWriter err = new StringWriter();
            int exit = PickleFlowCli.execute(new PrintWriter(out, true), new PrintWriter(err, true), args);
            assertThat(exit).isZero();
            assertThat(out.toString()).doesNotContainIgnoringCase("classpath").doesNotContain("JVM");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatesAsSarifWithEachCurrentProducerReportAsItsOwnRun() throws Exception {
        Path fixture = Path.of(Objects.requireNonNull(getClass().getResource(
                "/fixtures/neutral-producer/pickleflow.json")).toURI()).getParent();
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exit = PickleFlowCli.execute(new PrintWriter(out, true), new PrintWriter(err, true),
                "-C", fixture.toString(), "validate", "--format=sarif");

        assertThat(exit).as(err.toString()).isEqualTo(1);
        Map<String, Object> log = (Map<String, Object>) JsonCodec.parse(out.toString());
        assertThat(log).containsEntry("version", "2.1.0");
        List<Map<String, Object>> runs = (List<Map<String, Object>>) log.get("runs");
        assertThat(runs).extracting(run -> ((Map<String, Object>) ((Map<String, Object>) run.get("tool"))
                        .get("driver")).get("name"))
                .as("the stale report left out")
                .containsExactly("PickleFlow", "hand-written fixture of a Python collector");
        Map<String, Object> python = ((List<Map<String, Object>>) runs.get(1).get("results")).getFirst();
        assertThat(python).containsEntry("ruleId", "py/STEP_PARAMETER_UNANNOTATED").containsEntry("level", "error");
        Map<String, Object> rule = ((List<Map<String, Object>>) ((Map<String, Object>) ((Map<String, Object>)
                runs.get(1).get("tool")).get("driver")).get("rules")).getFirst();
        assertThat((Map<String, Object>) rule.get("shortDescription"))
                .as("described by the producer's own catalog").containsKey("text");
    }

    @Test
    void returnsUsageExitCodeForUnknownOption() {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exit = PickleFlowCli.execute(new PrintWriter(out, true), new PrintWriter(err, true), "--unknown-flag");
        assertThat(exit).isEqualTo(2);
        assertThat(err.toString()).contains("Unknown option");
    }

    @Test
    void reportsTheBuildVersion() {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();

        int exit = PickleFlowCli.execute(new PrintWriter(out, true), new PrintWriter(err, true), "--version");

        assertThat(exit).isZero();
        assertThat(out.toString()).contains(PickleFlowVersion.current());
    }

    @Test
    void executesValidateQueryFormatAndVocabularyCommandsAgainstWorkspace() throws Exception {
        GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                .tagType(new TagType("tags.Smoke", "Smoke", List.of(), "Smoke suite",
                        List.of(MetaTarget.SCENARIO), false, "", List.of()))
                .stepType(StepType.of("steps.py#ready", StepType.Kind.GIVEN, "the system is ready"))
                .build();
        Path dotPickleflow = workspace.resolve(".pickleflow");
        Files.createDirectories(dotPickleflow);
        Files.writeString(dotPickleflow.resolve("vocabulary.json"),
                JsonCodec.toJson(Vocabularies.write(vocabulary)), StandardCharsets.UTF_8);

        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "features": ["specs/**/*.feature"],
                  "vocabularies": [".pickleflow/vocabulary.json"],
                  "producers": [
                    { "name": "echo", "run": "echo refreshed", "watch": [] }
                  ],
                  "strictTags": true
                }
                """, StandardCharsets.UTF_8);

        Path specsDir = workspace.resolve("specs");
        Files.createDirectories(specsDir);
        Path featureFile = specsDir.resolve("app.feature");
        Files.writeString(featureFile, """
                Feature:   App
                @Smoke
                Scenario:  Ready
                Given  the system is ready
                """, StandardCharsets.UTF_8);

        // validate (--format=json)
        StringWriter validateOut = new StringWriter();
        StringWriter validateErr = new StringWriter();
        int validateExit = PickleFlowCli.execute(
                new PrintWriter(validateOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "validate", "--format=json");
        assertThat(validateExit).isZero();
        Map<String, @Nullable Object> validateJson = JsonCodec.parseObject(validateOut.toString().trim());
        assertThat(validateJson.get("valid")).isEqualTo(true);

        // query (--format=json)
        StringWriter queryOut = new StringWriter();
        int queryExit = PickleFlowCli.execute(
                new PrintWriter(queryOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "query", "--format=json", "@Smoke");
        assertThat(queryExit).isZero();
        Map<String, @Nullable Object> queryJson = JsonCodec.parseObject(queryOut.toString().trim());
        assertThat(queryJson.get("count")).isEqualTo(1L);

        // format --check (needs formatting -> exit 1), then --write (exit 0), then --check (exit 0)
        StringWriter checkOut = new StringWriter();
        int checkBefore = PickleFlowCli.execute(
                new PrintWriter(checkOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "format", "--check");
        assertThat(checkBefore).isEqualTo(1);
        assertThat(checkOut.toString()).contains("specs/app.feature");

        StringWriter writeOut = new StringWriter();
        int writeExit = PickleFlowCli.execute(
                new PrintWriter(writeOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "format", "--write");
        assertThat(writeExit).isZero();

        int checkAfter = PickleFlowCli.execute(
                new PrintWriter(new StringWriter(), true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "format", "--check");
        assertThat(checkAfter).isZero();

        // vocabulary show --format=json, check, refresh
        StringWriter showOut = new StringWriter();
        int showExit = PickleFlowCli.execute(
                new PrintWriter(showOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "vocabulary", "show", "--format=json");
        assertThat(showExit).isZero();
        assertThat(showOut.toString()).contains("the system is ready");

        StringWriter vocabCheckOut = new StringWriter();
        int vocabCheckExit = PickleFlowCli.execute(
                new PrintWriter(vocabCheckOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "vocabulary", "check");
        assertThat(vocabCheckExit).isZero();
        assertThat(vocabCheckOut.toString()).contains("0 problems");

        StringWriter refreshOut = new StringWriter();
        int refreshExit = PickleFlowCli.execute(
                new PrintWriter(refreshOut, true),
                new PrintWriter(validateErr, true),
                "-C", workspace.toString(), "vocabulary", "refresh");
        assertThat(refreshExit).isZero();
        assertThat(refreshOut.toString()).contains("echo: exit 0");
    }

    @Test
    void queryReturnsSoftwareExitWhenAFeatureCannotBeParsed() throws Exception {
        Files.writeString(workspace.resolve("broken.feature"), """
                Feature: Broken
                  Scenario: Bad row
                    Given a
                      | a | b |
                      | c |
                """, StandardCharsets.UTF_8);

        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int exit = PickleFlowCli.execute(
                new PrintWriter(out, true),
                new PrintWriter(err, true),
                "-C", workspace.toString(), "query", "--format=json", "@Smoke");

        assertThat(exit).isEqualTo(CommandLine.ExitCode.SOFTWARE);
        assertThat(out.toString()).contains("parseErrors");
    }
}
