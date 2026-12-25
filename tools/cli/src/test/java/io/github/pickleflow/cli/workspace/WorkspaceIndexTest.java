package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.interchange.bindings.Bindings;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
    void eachFeatureIsReadWithTheStepsAndParameterTypesOfItsDirectory() throws Exception {
        GherkinVocabulary shop = GherkinVocabulary.builder()
                .stepType(StepType.of("shop#pay", StepType.Kind.WHEN, "the shopper pays {amount}")
                        .withFeatureDirectories(List.of("src/test/resources/shop")))
                .parameterType(amount("Cents", "src/test/resources/shop"))
                .build();
        GherkinVocabulary bank = GherkinVocabulary.builder()
                .stepType(StepType.of("bank#pay", StepType.Kind.WHEN, "the client pays {amount}")
                        .withFeatureDirectories(List.of("bank")))
                .parameterType(amount("Money", "bank"))
                .parameterType(amount("Stale", "src/test/resources/shop"))
                .build();
        for (String name : List.of("shop", "bank")) {
            Path dir = workspace.resolve(name + "/build/classes/java/test/META-INF/pickleflow");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("vocabulary.json"), JsonCodec.toJson(Vocabularies.write(
                    name.equals("shop") ? shop : bank)), StandardCharsets.UTF_8);
        }

        WorkspaceIndex.Snapshot snapshot = new WorkspaceIndex(WorkspaceConfig.defaults(workspace)).snapshot();

        assertThat(snapshot.problems()).isEmpty();
        GherkinLanguage shopFeatures = snapshot.language("app/src/test/resources/shop/pay.feature");
        assertThat(shopFeatures.stepTypes()).extracting(StepType::id).containsExactly("shop#pay");
        // the vocabularies are read in path order, bank's first: shop's {amount} stands for bank's stale one there
        assertThat(shopFeatures.parameterTypes()).filteredOn(type -> type.placeholder().equals("{amount}"))
                .extracting(ParameterTypeSchema::type).containsExactly("Cents");
        assertThat(problems(shopFeatures, "When the shopper pays 12")).isEmpty();
        assertThat(problems(shopFeatures, "When the client pays 12")).isNotEmpty();

        GherkinLanguage bankFeatures = snapshot.language("bank/pay.feature");
        assertThat(bankFeatures.stepTypes()).extracting(StepType::id).containsExactly("bank#pay");
        assertThat(problems(bankFeatures, "When the client pays 12")).isEmpty();
        assertThat(snapshot.language("bank/other.feature")).isSameAs(bankFeatures);

        assertThat(snapshot.language("elsewhere/pay.feature").stepTypes()).isEmpty();
        assertThat(snapshot.language().stepTypes()).extracting(StepType::id).containsExactly("bank#pay", "shop#pay");
    }

    @Test
    void eachModulesVocabularyAndBindingsApplyToItsOwnFeatures() throws Exception {
        for (String module : List.of("cart", "bank")) {
            GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                    .stepType(StepType.of(module + "#pay", StepType.Kind.WHEN, "the " + module + " pays"))
                    .origin(new GherkinVocabulary.Origin("indexer", "2026-12-23T00:00:00Z", "fp-" + module,
                            List.of("../../../../../../src/test/resources/")))
                    .build();
            Path written = workspace.resolve(module + "/build/classes/java/test/META-INF/pickleflow");
            Files.createDirectories(written);
            Files.writeString(written.resolve("vocabulary.json"), JsonCodec.toJson(Vocabularies.write(vocabulary)),
                    StandardCharsets.UTF_8);
            Files.writeString(written.resolve("bindings.json"), JsonCodec.toJson(new Bindings("indexer",
                    "fp-" + module, List.of(Bindings.Binding.of(Bindings.Kind.AROUND, module + "#around"))).write()),
                    StandardCharsets.UTF_8);
        }
        GherkinVocabulary anywhere = GherkinVocabulary.builder()
                .stepType(StepType.of("web#visit", StepType.Kind.GIVEN, "the user visits"))
                .build();
        Files.createDirectories(workspace.resolve(".pickleflow"));
        Files.writeString(workspace.resolve(".pickleflow/vocabulary.json"),
                JsonCodec.toJson(Vocabularies.write(anywhere)), StandardCharsets.UTF_8);

        WorkspaceIndex.Snapshot snapshot = new WorkspaceIndex(WorkspaceConfig.defaults(workspace)).snapshot();

        assertThat(snapshot.problems()).isEmpty();
        String cartFeature = "cart/src/test/resources/shop/pay.feature";
        assertThat(snapshot.language(cartFeature).stepTypes()).extracting(StepType::id)
                .containsExactlyInAnyOrder("cart#pay", "web#visit");
        assertThat(problems(snapshot.language(cartFeature), "When the bank pays")).isNotEmpty();
        assertThat(snapshot.language("bank/src/test/resources/pay.feature").stepTypes()).extracting(StepType::id)
                .containsExactlyInAnyOrder("bank#pay", "web#visit");
        // under no module's features: read with every vocabulary, as a file whose place is not known
        assertThat(snapshot.language("docs/pay.feature").stepTypes()).hasSize(3);
        assertThat(snapshot.vocabulary().stepTypes()).hasSize(3);

        ProducerBindings cart = snapshot.bindings().stream()
                .filter(document -> document.bindings().get(0).id().equals("cart#around")).findFirst().orElseThrow();
        assertThat(snapshot.applies(cart, cartFeature)).isTrue();
        assertThat(snapshot.applies(cart, "bank/src/test/resources/pay.feature")).isFalse();
        assertThat(snapshot.applies(cart, "docs/pay.feature")).isTrue();
        assertThat(snapshot.applies(cart, null)).isTrue();
    }

    @Test
    void aFileUnderNestedFeatureRootsIsTheInnermostModules() throws Exception {
        // the root module's features are its directory, which holds the app module's
        Map<String, String> roots = Map.of("", "../../../../../../", "app", "../../../../../../src/test/resources/");
        for (Map.Entry<String, String> module : roots.entrySet()) {
            String name = module.getKey().isEmpty() ? "root" : module.getKey();
            GherkinVocabulary vocabulary = GherkinVocabulary.builder()
                    .stepType(StepType.of(name + "#step", StepType.Kind.GIVEN, "a " + name + " step"))
                    .origin(new GherkinVocabulary.Origin("indexer", "2026-12-23T00:00:00Z", "fp-" + name,
                            List.of(module.getValue())))
                    .build();
            Path written = workspace.resolve((module.getKey().isEmpty() ? "" : module.getKey() + "/")
                    + "build/classes/java/test/META-INF/pickleflow");
            Files.createDirectories(written);
            Files.writeString(written.resolve("vocabulary.json"), JsonCodec.toJson(Vocabularies.write(vocabulary)),
                    StandardCharsets.UTF_8);
            Files.writeString(written.resolve("bindings.json"), JsonCodec.toJson(new Bindings("indexer",
                    "fp-" + name, List.of(Bindings.Binding.of(Bindings.Kind.AROUND, name + "#around"))).write()),
                    StandardCharsets.UTF_8);
        }

        WorkspaceIndex.Snapshot snapshot = new WorkspaceIndex(WorkspaceConfig.defaults(workspace)).snapshot();

        assertThat(snapshot.problems()).isEmpty();
        String appFeature = "app/src/test/resources/pay.feature";
        assertThat(snapshot.language(appFeature).stepTypes()).extracting(StepType::id).containsExactly("app#step");
        assertThat(snapshot.language("features/pay.feature").stepTypes()).extracting(StepType::id)
                .containsExactly("root#step");
        // outside the app's features, though inside its directory: the root module's
        assertThat(snapshot.language("app/docs/pay.feature").stepTypes()).extracting(StepType::id)
                .containsExactly("root#step");

        ProducerBindings app = bindingsOf(snapshot, "app#around");
        ProducerBindings root = bindingsOf(snapshot, "root#around");
        assertThat(snapshot.applies(app, appFeature)).isTrue();
        assertThat(snapshot.applies(root, appFeature)).isFalse();
        assertThat(snapshot.applies(root, "features/pay.feature")).isTrue();
        assertThat(snapshot.applies(app, "features/pay.feature")).isFalse();
    }

    private static ProducerBindings bindingsOf(WorkspaceIndex.Snapshot snapshot, String id) {
        return snapshot.bindings().stream().filter(document -> document.bindings().get(0).id().equals(id))
                .findFirst().orElseThrow();
    }

    @Test
    void aFeatureRootNamingNoLocalDirectoryIsReportedAndHoldsNothing() throws Exception {
        GherkinVocabulary remote = GherkinVocabulary.builder()
                .stepType(StepType.of("remote#step", StepType.Kind.GIVEN, "a remote step"))
                .origin(new GherkinVocabulary.Origin("indexer", "2026-12-23T00:00:00Z", "fp",
                        List.of("https://example.invalid/features/")))
                .build();
        GherkinVocabulary local = GherkinVocabulary.builder()
                .stepType(StepType.of("local#step", StepType.Kind.GIVEN, "a local step"))
                .origin(new GherkinVocabulary.Origin("indexer", "2026-12-23T00:00:00Z", "fp2",
                        List.of("../../../../../../features/")))
                .build();
        for (String module : List.of("remote", "local")) {
            Path written = workspace.resolve(module + "/build/classes/java/test/META-INF/pickleflow");
            Files.createDirectories(written);
            Files.writeString(written.resolve("vocabulary.json"), JsonCodec.toJson(Vocabularies.write(
                    module.equals("remote") ? remote : local)), StandardCharsets.UTF_8);
        }

        WorkspaceIndex.Snapshot snapshot = new WorkspaceIndex(WorkspaceConfig.defaults(workspace)).snapshot();

        assertThat(snapshot.problems()).singleElement().satisfies(problem -> assertThat(problem.path())
                .isEqualTo("vocabulary.json:origin.featureRoots[0]"));
        assertThat(snapshot.language("local/features/a.feature").stepTypes()).extracting(StepType::id)
                .containsExactly("local#step");
    }

    private static ParameterTypeSchema amount(String type, String directory) {
        return new ParameterTypeSchema("{amount}", List.of("[0-9]+"), 0, "", type, "")
                .withFeatureDirectories(List.of(directory));
    }

    private static List<String> problems(GherkinLanguage language, String step) {
        SyntaxTree tree = language.parse("Feature: Pay\n  Scenario: Pay\n    " + step + "\n");
        return language.diagnostics(tree).stream().map(diagnostic -> diagnostic.problem().name()).toList();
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
    void aWindowsValueEndingInBackslashesStaysOneArgument() {
        assertThat(WorkspaceIndex.quoteForShell("C:\\work\\", true)).isEqualTo("\"C:\\work\\\\\"");
        for (String value : List.of("C:\\work\\", "a\\\\", "\\", "C:\\my work\\billing", "@smoke and not @wip", "")) {
            String commandLine = "gradlew.bat test " + WorkspaceIndex.quoteForShell(value, true) + " --info";
            assertThat(windowsArguments(commandLine)).as(commandLine)
                    .containsExactly("gradlew.bat", "test", value, "--info");
        }
    }

    /**
     * Splits {@code commandLine} into arguments as the Microsoft C runtime does: 2n backslashes then a quote are n
     * backslashes and a quote that opens or closes, 2n+1 are n and a literal quote, and backslashes before anything
     * else are themselves.
     */
    private static List<String> windowsArguments(String commandLine) {
        List<String> arguments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        int i = 0;
        while (i < commandLine.length()) {
            char c = commandLine.charAt(i);
            if (c == '\\') {
                int backslashes = 0;
                while (i < commandLine.length() && commandLine.charAt(i) == '\\') {
                    backslashes++;
                    i++;
                }
                if (i < commandLine.length() && commandLine.charAt(i) == '"') {
                    current.append("\\".repeat(backslashes / 2));
                    if (backslashes % 2 == 1) {
                        current.append('"');
                        i++;
                    }
                } else {
                    current.append("\\".repeat(backslashes));
                }
                started = true;
            } else if (c == '"') {
                quoted = !quoted;
                started = true;
                i++;
            } else if (c == ' ' && !quoted) {
                if (started) {
                    arguments.add(current.toString());
                    current.setLength(0);
                    started = false;
                }
                i++;
            } else {
                current.append(c);
                started = true;
                i++;
            }
        }
        if (started) {
            arguments.add(current.toString());
        }
        return arguments;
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
