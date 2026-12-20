package io.pickleflow.cli.workspace;

import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceIndexTest {

    @TempDir
    Path workspace;

    @TempDir
    Path outside;

    @Test
    void discoversAndMergesVocabulariesWithoutConfig() throws Exception {
        GherkinVocabulary jsVocab = GherkinVocabulary.builder()
                .stepType(StepType.of("checkout.ts#pay", StepType.Kind.WHEN, "the user pays {int}"))
                .build();
        Path dotPickleflow = workspace.resolve(".pickleflow");
        Files.createDirectories(dotPickleflow);
        Files.writeString(dotPickleflow.resolve("vocabulary.json"),
                JsonCodec.toJson(Vocabularies.write(jsVocab)), StandardCharsets.UTF_8);

        GherkinVocabulary jvmVocab = GherkinVocabulary.builder()
                .tagType(new TagType("shop.Retry", "Retry", List.of(), "Retries",
                        List.of(MetaTarget.SCENARIO), false, "", List.of()))
                .stepType(StepType.of("CartSteps#open", StepType.Kind.GIVEN, "an open cart"))
                .build();
        Path metaInf = workspace.resolve("build/classes/java/test/META-INF/pickleflow");
        Files.createDirectories(metaInf);
        Files.writeString(metaInf.resolve("vocabulary.json"),
                JsonCodec.toJson(Vocabularies.write(jvmVocab)), StandardCharsets.UTF_8);

        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.defaults(workspace));
        WorkspaceIndex.Snapshot snapshot = index.snapshot();

        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.vocabularySources()).hasSize(2);
        assertThat(snapshot.vocabulary().stepTypes())
                .extracting(StepType::id)
                .containsExactly("checkout.ts#pay", "CartSteps#open");
        assertThat(snapshot.vocabulary().tagTypes())
                .extracting(TagType::name)
                .containsExactly("Retry");
    }

    @Test
    void loadsPickleflowJsonGlobsProducersAndStrictTags() throws Exception {
        GherkinVocabulary webVocab = GherkinVocabulary.builder()
                .stepType(StepType.of("web#visit", StepType.Kind.GIVEN, "the user visits {string}"))
                .build();
        Path customDir = workspace.resolve("generated/vocab");
        Files.createDirectories(customDir);
        Files.writeString(customDir.resolve("web.json"),
                JsonCodec.toJson(Vocabularies.write(webVocab)), StandardCharsets.UTF_8);

        Path specsDir = workspace.resolve("e2e/checkout");
        Files.createDirectories(specsDir);
        Files.writeString(specsDir.resolve("cart.feature"), "Feature: Cart\n", StandardCharsets.UTF_8);

        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "features": ["e2e/**/*.feature"],
                  "vocabularies": ["generated/**/*.json"],
                  "producers": [
                    { "name": "ok", "run": "echo produced", "watch": ["e2e/**/*.ts"] },
                    { "name": "fail", "run": "exit 1", "watch": [] }
                  ],
                  "runners": {
                    "default": "echo ran:{query}:{path}"
                  },
                  "strictTags": true
                }
                """, StandardCharsets.UTF_8);

        WorkspaceConfig config = WorkspaceConfig.load(workspace, null, false, true);
        assertThat(config.strictTags()).isTrue();
        assertThat(config.producers()).hasSize(2);
        assertThat(config.runners()).containsKey("default");

        WorkspaceIndex index = new WorkspaceIndex(config);
        WorkspaceIndex.Snapshot snapshot = index.snapshot();
        assertThat(snapshot.language().strictTags()).isTrue();
        assertThat(snapshot.vocabulary().stepTypes()).extracting(StepType::id).containsExactly("web#visit");
        assertThat(index.discoverFeatureFiles((List<String>) null))
                .containsExactly(specsDir.resolve("cart.feature"));

        StringWriter err = new StringWriter();
        List<WorkspaceIndex.ProducerResult> okOnly = index.runProducers("ok", new PrintWriter(err, true));
        assertThat(okOnly).singleElement().satisfies(result -> {
            assertThat(result.name()).isEqualTo("ok");
            assertThat(result.exitCode()).isZero();
            assertThat(result.output()).contains("produced");
        });

        List<WorkspaceIndex.ProducerResult> all = index.runProducers(null, new PrintWriter(err, true));
        assertThat(all).extracting(WorkspaceIndex.ProducerResult::exitCode).containsExactly(0, 1);

        WorkspaceIndex.RunnerResult runnerResult = index.runScenarios(null, "@Smoke", "e2e/checkout/cart.feature");
        assertThat(runnerResult.runner()).isEqualTo("default");
        assertThat(runnerResult.exitCode()).isZero();
        assertThat(runnerResult.output()).contains("ran:@Smoke:e2e/checkout/cart.feature");

        assertThatThrownBy(() -> index.runScenarios("missing", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown runner");
    }

    @Test
    void reportsInvalidVocabularyJsonAsProblemAndRefreshesWhenMarkedDirty() throws Exception {
        Path dotPickleflow = workspace.resolve(".pickleflow");
        Files.createDirectories(dotPickleflow);
        Path vocabFile = dotPickleflow.resolve("vocabulary.json");
        Files.writeString(vocabFile, "{not-valid-json", StandardCharsets.UTF_8);

        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.defaults(workspace));
        WorkspaceIndex.Snapshot first = index.snapshot();
        assertThat(first.problems()).isNotEmpty();

        GherkinVocabulary valid = GherkinVocabulary.builder()
                .stepType(StepType.of("steps.py#hello", StepType.Kind.GIVEN, "hello world"))
                .build();
        Files.writeString(vocabFile, JsonCodec.toJson(Vocabularies.write(valid)), StandardCharsets.UTF_8);
        index.markDirty();

        WorkspaceIndex.Snapshot refreshed = index.snapshot();
        assertThat(refreshed.problems()).isEmpty();
        assertThat(refreshed.vocabulary().stepTypes())
                .extracting(StepType::id)
                .containsExactly("steps.py#hello");
    }

    @Test
    void rejectsPathEscapingWorkspaceRoot() {
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.defaults(workspace));

        assertThatThrownBy(() -> index.resolveWorkspacePath("../outside.feature"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("escapes workspace root");
    }

    @Test
    void runnerPlaceholdersAreShellQuotedSoValuesCannotInjectCommands() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
        Path marker = workspace.resolve("injected");
        String query = "\"'$(touch " + marker + ")'\"";
        String path = "x'; touch " + marker + "; echo '";
        Files.writeString(workspace.resolve("pickleflow.json"), """
                { "runners": { "default": "printf '%s|%s' {query} {path}" } }
                """, StandardCharsets.UTF_8);

        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));
        WorkspaceIndex.RunnerResult result = index.runScenarios(null, query, path);

        assertThat(result.exitCode()).isZero();
        assertThat(result.output()).isEqualTo(query + "|" + path);
        assertThat(marker).doesNotExist();
    }

    @Test
    void quoteForShellMakesPosixValuesSingleWordsAndRejectsUnsafeWindowsValues() {
        assertThat(WorkspaceIndex.quoteForShell("a b", false)).isEqualTo("'a b'");
        assertThat(WorkspaceIndex.quoteForShell("it's", false)).isEqualTo("'it'\\''s'");
        assertThat(WorkspaceIndex.quoteForShell("a b", true)).isEqualTo("\"a b\"");
        assertThatThrownBy(() -> WorkspaceIndex.quoteForShell("a%b", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cmd.exe");
    }

    @Test
    void rejectsSymlinksThatEscapeTheWorkspace() throws Exception {
        Files.writeString(outside.resolve("secret.feature"), "Feature: Secret\n", StandardCharsets.UTF_8);
        Path featureLink = workspace.resolve("link.feature");
        Path dirLink = workspace.resolve("linkdir");
        try {
            Files.createSymbolicLink(featureLink, outside.resolve("secret.feature"));
            Files.createDirectories(outside.resolve("dir"));
            Files.writeString(outside.resolve("dir/nested.feature"), "Feature: Nested\n", StandardCharsets.UTF_8);
            Files.createSymbolicLink(dirLink, outside.resolve("dir"));
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.assumeTrue(false, "Symbolic links are not supported on this platform");
        }

        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.defaults(workspace));

        assertThatThrownBy(() -> index.resolveWorkspacePath("link.feature"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("escapes workspace root");
        assertThatThrownBy(() -> index.resolveWorkspacePath("linkdir/nested.feature"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("escapes workspace root");
        assertThatThrownBy(() -> index.resolveWorkspacePath("linkdir/new.feature"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("escapes workspace root");
        assertThat(index.discoverFeatureFiles((List<String>) null)).isEmpty();
    }

    @Test
    void boundsCommandRunTimeOutputAndStdin() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "runners": {
                    "limit": "printf '123456789012345678901234567890'",
                    "slow": "sleep 30",
                    "stdin": "if read line; then echo got:$line; else echo eof; fi"
                  },
                  "commandTimeoutSeconds": 1,
                  "maxCommandOutputBytes": 20
                }
                """, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(workspace, null, false, false);
        assertThat(config.commandTimeoutSeconds()).isEqualTo(1);
        assertThat(config.maxCommandOutputBytes()).isEqualTo(20);
        WorkspaceIndex index = new WorkspaceIndex(config);

        WorkspaceIndex.RunnerResult limited = index.runScenarios("limit", null, null);
        assertThat(limited.exitCode()).isZero();
        assertThat(limited.output())
                .startsWith("12345678901234567890")
                .contains("truncated");

        WorkspaceIndex.RunnerResult pending = index.runScenarios("stdin", null, null);
        assertThat(pending.exitCode()).isZero();
        assertThat(pending.output()).contains("eof");

        assertThatThrownBy(() -> index.runScenarios("slow", null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("timed out");
    }

    @Test
    void explicitFeaturePathsMustBeFeatureFiles() throws Exception {
        Files.writeString(workspace.resolve("notes.txt"), "Feature: Not a feature file\n",
                StandardCharsets.UTF_8);
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.defaults(workspace));

        assertThatThrownBy(() -> index.discoverFeatureFiles(List.of("notes.txt")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(".feature");
    }

    @Test
    void runScenariosDoesNotReExpandPlaceholdersAcrossSubstitutedValues() throws Exception {
        Assumptions.assumeFalse(
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win"));
        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "runners": {
                    "echo": "printf '%s' {query}"
                  }
                }
                """, StandardCharsets.UTF_8);
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));

        WorkspaceIndex.RunnerResult result = index.runScenarios(
                "echo", "scenario:\"{path}\"", "$(echo INJECTED)");
        assertThat(result.output()).doesNotContain("INJECTED");
    }
}
