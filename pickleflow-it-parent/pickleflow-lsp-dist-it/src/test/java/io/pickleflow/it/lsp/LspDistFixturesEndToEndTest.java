package io.pickleflow.it.lsp;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FoldingRange;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.SemanticTokens;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@NullUnmarked
class LspDistFixturesEndToEndTest {

    private static final class RecordingClient implements LanguageClient {

        final BlockingQueue<PublishDiagnosticsParams> diagnostics = new LinkedBlockingQueue<>();

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams params) {
            diagnostics.add(params);
        }

        @Override
        public void showMessage(MessageParams messageParams) {
        }

        @Override
        public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams requestParams) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void logMessage(MessageParams message) {
        }
    }

    @Test
    void verifiesRealFixtureFilesForPassingWarningsAndFailingCases(@TempDir Path workspace)
            throws ExecutionException, IOException, InterruptedException, TimeoutException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null);

        Path distJar = Path.of(System.getProperty("pickleflow.lsp.dist.jar"));
        assertThat(distJar).exists();

        Path srcRoot = Files.createDirectories(workspace.resolve("src/test/java"));
        Path classesRoot = Files.createDirectories(workspace.resolve("target/test-classes"));
        Path glueDir = Files.createDirectories(srcRoot.resolve("demo"));

        Path smokeFile = copyResource("fixtures/glue/demo/Smoke.java", glueDir.resolve("Smoke.java"));
        Path retryFile = copyResource("fixtures/glue/demo/Retry.java", glueDir.resolve("Retry.java"));
        Path legacyTagFile = copyResource("fixtures/glue/demo/LegacyTag.java", glueDir.resolve("LegacyTag.java"));
        Path issueFile = copyResource("fixtures/glue/demo/Issue.java", glueDir.resolve("Issue.java"));
        Path oldJavaTagFile = copyResource("fixtures/glue/demo/OldJavaTag.java", glueDir.resolve("OldJavaTag.java"));
        Path contactFile = copyResource("fixtures/glue/demo/Contact.java", glueDir.resolve("Contact.java"));
        Path ownerFile = copyResource("fixtures/glue/demo/Owner.java", glueDir.resolve("Owner.java"));
        Path arrangeFile = copyResource("fixtures/glue/demo/Arrange.java", glueDir.resolve("Arrange.java"));
        Path shopGlueFile = copyResource("fixtures/glue/demo/ShopGlue.java", glueDir.resolve("ShopGlue.java"));

        int compiled = compiler.run(null, null, null,
                "-cp", System.getProperty("java.class.path"),
                "-d", classesRoot.toString(),
                smokeFile.toString(),
                retryFile.toString(),
                legacyTagFile.toString(),
                issueFile.toString(),
                oldJavaTagFile.toString(),
                contactFile.toString(),
                ownerFile.toString(),
                arrangeFile.toString(),
                shopGlueFile.toString());
        assertThat(compiled).isZero();

        Path featuresRoot = Files.createDirectories(workspace.resolve("src/test/resources/features"));

        Process process = new ProcessBuilder(resolveJavaExecutable(), "-jar", distJar.toAbsolutePath().toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();

        RecordingClient client = new RecordingClient();
        var launcher = LSPLauncher.createClientLauncher(client, process.getInputStream(), process.getOutputStream());
        Future<Void> listening = launcher.startListening();
        LanguageServer server = launcher.getRemoteProxy();

        try {
            InitializeParams init = new InitializeParams();
            init.setCapabilities(new ClientCapabilities());
            init.setWorkspaceFolders(List.of(new WorkspaceFolder(workspace.toUri().toString(), "fixtures")));
            init.setInitializationOptions(Map.of(
                    "jvm.classpath", classesRoot.toString(),
                    "jvm.sourcepath", srcRoot.toString(),
                    "dialects", "builtIn"));
            server.initialize(init).get(15, TimeUnit.SECONDS);
            server.initialized(new InitializedParams());

            // 1. Passing fixtures
            String standardUri = openFixture(server, featuresRoot, "passing/standard-gherkin.feature");
            assertThat(awaitDiagnostics(client, standardUri)).isEmpty();
            SemanticTokens standardTokens = server.getTextDocumentService()
                    .semanticTokensFull(new SemanticTokensParams(new TextDocumentIdentifier(standardUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(standardTokens.getData()).isNotEmpty();
            Either<List<? extends Location>, List<? extends LocationLink>> stepDef = server.getTextDocumentService()
                    .definition(new DefinitionParams(new TextDocumentIdentifier(standardUri), new Position(4, 15)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(stepDef.getLeft()).singleElement()
                    .extracting(Location::getUri)
                    .isEqualTo(shopGlueFile.toUri().toString());

            String extendedUri = openFixture(server, featuresRoot, "passing/extended-gherkin.feature");
            assertThat(awaitDiagnostics(client, extendedUri)).isEmpty();
            Hover hover = server.getTextDocumentService()
                    .hover(new HoverParams(new TextDocumentIdentifier(extendedUri), new Position(6, 15)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(hover).isNotNull();
            assertThat(hover.getContents().getRight().getValue()).contains("Stocks an item");

            String caseUri = openFixture(server, featuresRoot, "passing/case-insensitive-keywords.feature");
            assertThat(awaitDiagnostics(client, caseUri)).isEmpty();
            SemanticTokens caseTokens = server.getTextDocumentService()
                    .semanticTokensFull(new SemanticTokensParams(new TextDocumentIdentifier(caseUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(caseTokens.getData()).isNotEmpty();
            List<? extends TextEdit> formatted = server.getTextDocumentService()
                    .formatting(new DocumentFormattingParams(
                            new TextDocumentIdentifier(caseUri), new FormattingOptions(2, true)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(formatted).isNotNull();

            String richTagsUri = openFixture(server, featuresRoot, "passing/rich-extended-tags.feature");
            assertThat(awaitDiagnostics(client, richTagsUri)).isEmpty();

            String localizedUri = openFixture(server, featuresRoot, "passing/localized-dialects.feature");
            assertThat(awaitDiagnostics(client, localizedUri)).isEmpty();

            String starStepsUri = openFixture(server, featuresRoot,
                    "passing/placeholders-expressions-and-star-steps.feature");
            assertThat(awaitDiagnostics(client, starStepsUri)).isEmpty();
            List<Either<SymbolInformation, DocumentSymbol>> symbols = server.getTextDocumentService()
                    .documentSymbol(new DocumentSymbolParams(new TextDocumentIdentifier(starStepsUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(symbols).hasSize(1);
            List<FoldingRange> folds = server.getTextDocumentService()
                    .foldingRange(new FoldingRangeRequestParams(new TextDocumentIdentifier(starStepsUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(folds).isNotEmpty();
            List<? extends CodeLens> lenses = server.getTextDocumentService()
                    .codeLens(new CodeLensParams(new TextDocumentIdentifier(starStepsUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(lenses.size()).isGreaterThanOrEqualTo(6);

            String multiFeatureUri = openFixture(server, featuresRoot,
                    "passing/multi-feature-and-mixed-directives.feature");
            assertThat(awaitDiagnostics(client, multiFeatureUri)).isEmpty();

            String nestedMetaUri = openFixture(server, featuresRoot,
                    "passing/nested-meta-tags-and-composed-steps.feature");
            assertThat(awaitDiagnostics(client, nestedMetaUri)).isEmpty();

            String ruleBgUri = openFixture(server, featuresRoot,
                    "passing/rule-backgrounds-and-comments.feature");
            assertThat(awaitDiagnostics(client, ruleBgUri)).isEmpty();

            String unicodeUri = openFixture(server, featuresRoot,
                    "passing/unicode-and-single-quoted-tags.feature");
            assertThat(awaitDiagnostics(client, unicodeUri)).isEmpty();

            // 2. Warning fixtures
            String deprecatedUri = openFixture(server, featuresRoot, "warnings/deprecated-usage.feature");
            List<Diagnostic> deprecatedDiags = awaitDiagnostics(client, deprecatedUri);
            assertThat(deprecatedDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Warning);
            assertThat(codesOf(deprecatedDiags))
                    .containsExactlyInAnyOrder("META_TAG_DEPRECATED", "STEP_DEPRECATED");

            String javaDeprecatedUri = openFixture(server, featuresRoot,
                    "warnings/deprecated-java-annotations.feature");
            List<Diagnostic> javaDeprecatedDiags = awaitDiagnostics(client, javaDeprecatedUri);
            assertThat(javaDeprecatedDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Warning);
            assertThat(codesOf(javaDeprecatedDiags))
                    .containsExactlyInAnyOrder("META_TAG_DEPRECATED", "STEP_DEPRECATED");

            String lintsUri = openFixture(server, featuresRoot, "warnings/outline-and-lints.feature");
            List<Diagnostic> lintDiags = awaitDiagnostics(client, lintsUri);
            assertThat(lintDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Warning);
            assertThat(codesOf(lintDiags)).containsExactlyInAnyOrder(
                    "NAME_MISSING",
                    "SCENARIO_WITHOUT_STEPS",
                    "OUTLINE_WITHOUT_EXAMPLES",
                    "OUTLINE_UNKNOWN_PARAMETER",
                    "STEP_UNIMPLEMENTED");
            Diagnostic unknownParamDiag = lintDiags.stream()
                    .filter(d -> "OUTLINE_UNKNOWN_PARAMETER".equals(d.getCode().getLeft()))
                    .findFirst()
                    .orElseThrow();
            List<Either<Command, CodeAction>> outlineActions = server.getTextDocumentService()
                    .codeAction(new CodeActionParams(
                            new TextDocumentIdentifier(lintsUri),
                            unknownParamDiag.getRange(),
                            new CodeActionContext(List.of(unknownParamDiag))))
                    .get(15, TimeUnit.SECONDS);
            assertThat(outlineActions).extracting(a -> a.getRight().getTitle())
                    .contains("Add column 'missing' to Examples");

            String noHeaderUri = openFixture(server, featuresRoot, "warnings/extended-without-header.feature");
            List<Diagnostic> noHeaderDiags = awaitDiagnostics(client, noHeaderUri);
            assertThat(noHeaderDiags).singleElement().satisfies(diag -> {
                assertThat(diag.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
                assertThat(diag.getCode().getLeft()).isEqualTo("EXTENDED_SYNTAX_WITHOUT_HEADER");
            });
            List<Either<Command, CodeAction>> actions = server.getTextDocumentService()
                    .codeAction(new CodeActionParams(
                            new TextDocumentIdentifier(noHeaderUri),
                            noHeaderDiags.get(0).getRange(),
                            new CodeActionContext(noHeaderDiags)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(actions).extracting(a -> a.getRight().getTitle())
                    .contains("Add '# extended: true' header");

            String noFeatureUri = openFixture(server, featuresRoot, "warnings/no-feature.feature");
            List<Diagnostic> noFeatureDiags = awaitDiagnostics(client, noFeatureUri);
            assertThat(noFeatureDiags).singleElement().satisfies(diag -> {
                assertThat(diag.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
                assertThat(diag.getCode().getLeft()).isEqualTo("NO_FEATURE");
            });

            String repeatedUri = openFixture(server, featuresRoot, "warnings/repeated-feature-name.feature");
            List<Diagnostic> repeatedDiags = awaitDiagnostics(client, repeatedUri);
            assertThat(repeatedDiags).singleElement().satisfies(diag -> {
                assertThat(diag.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
                assertThat(diag.getCode().getLeft()).isEqualTo("FEATURE_NAME_REPEATED");
                assertThat(diag.getRelatedInformation()).hasSize(1);
                assertThat(diag.getRelatedInformation().get(0).getLocation().getUri()).isEqualTo(repeatedUri);
            });

            String rowMismatchUri = openFixture(server, featuresRoot,
                    "warnings/outline-row-step-mismatch.feature");
            List<Diagnostic> rowMismatchDiags = awaitDiagnostics(client, rowMismatchUri);
            assertThat(rowMismatchDiags).singleElement().satisfies(diag -> {
                assertThat(diag.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
                assertThat(diag.getCode().getLeft()).isEqualTo("STEP_UNIMPLEMENTED");
            });

            String multiLintUri = openFixture(server, featuresRoot, "warnings/multiple-lint-warnings.feature");
            List<Diagnostic> multiLintDiags = awaitDiagnostics(client, multiLintUri);
            assertThat(multiLintDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Warning);
            assertThat(codesOf(multiLintDiags)).containsExactlyInAnyOrder(
                    "NAME_MISSING",
                    "NAME_MISSING",
                    "NAME_MISSING",
                    "SCENARIO_WITHOUT_STEPS",
                    "OUTLINE_WITHOUT_EXAMPLES",
                    "SCENARIO_WITHOUT_STEPS",
                    "SCENARIO_WITHOUT_STEPS");

            String allCapsUri = openFixture(server, featuresRoot,
                    "warnings/all-caps-and-mixed-case-warnings.feature");
            List<Diagnostic> allCapsDiags = awaitDiagnostics(client, allCapsUri);
            assertThat(allCapsDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Warning);
            assertThat(codesOf(allCapsDiags))
                    .containsExactlyInAnyOrder("OUTLINE_WITHOUT_EXAMPLES", "STEP_UNIMPLEMENTED");

            // 3. Failing fixtures
            String syntaxUri = openFixture(server, featuresRoot, "failing/syntax-errors.feature");
            List<Diagnostic> syntaxDiags = awaitDiagnostics(client, syntaxUri);
            assertThat(syntaxDiags).anyMatch(d -> d.getSeverity() == DiagnosticSeverity.Error);
            assertThat(codesOf(syntaxDiags)).contains(
                    "TAGS_ON_BACKGROUND",
                    "ROW_WIDTH",
                    "STEP_AFTER_EXAMPLES",
                    "DOCSTRING_NOT_CLOSED");

            String headerErrUri = openFixture(server, featuresRoot, "failing/header-and-directive-errors.feature");
            List<Diagnostic> headerErrDiags = awaitDiagnostics(client, headerErrUri);
            assertThat(headerErrDiags).anyMatch(d -> d.getSeverity() == DiagnosticSeverity.Error);
            assertThat(codesOf(headerErrDiags)).contains(
                    "UNKNOWN_LANGUAGE",
                    "EXTENDED_FLAG_INVALID",
                    "UNEXPECTED_HEADER",
                    "UNEXPECTED_STEP",
                    "BACKGROUND_MISPLACED");

            String tagErrUri = openFixture(server, featuresRoot, "failing/tag-syntax-errors.feature");
            List<Diagnostic> tagErrDiags = awaitDiagnostics(client, tagErrUri);
            assertThat(tagErrDiags).anyMatch(d -> d.getSeverity() == DiagnosticSeverity.Error);
            assertThat(codesOf(tagErrDiags)).contains(
                    "TAGS_NOT_SEPARATED",
                    "TAG_WITHOUT_NAME",
                    "ATTRIBUTE_REPEATED",
                    "NULL_VALUE",
                    "ESCAPE_INVALID",
                    "UNEXPECTED_TOKEN",
                    "TAG_NOT_CLOSED",
                    "TAGS_WITHOUT_ELEMENT");
            Diagnostic adjacentTagsDiag = tagErrDiags.stream()
                    .filter(d -> "TAGS_NOT_SEPARATED".equals(d.getCode().getLeft()))
                    .findFirst()
                    .orElseThrow();
            List<Either<Command, CodeAction>> separateTagActions = server.getTextDocumentService()
                    .codeAction(new CodeActionParams(
                            new TextDocumentIdentifier(tagErrUri),
                            adjacentTagsDiag.getRange(),
                            new CodeActionContext(List.of(adjacentTagsDiag))))
                    .get(15, TimeUnit.SECONDS);
            assertThat(separateTagActions).extracting(a -> a.getRight().getTitle())
                    .contains("Insert space between tags");

            String tableErrUri = openFixture(server, featuresRoot, "failing/table-and-argument-errors.feature");
            List<Diagnostic> tableErrDiags = awaitDiagnostics(client, tableErrUri);
            assertThat(tableErrDiags).anyMatch(d -> d.getSeverity() == DiagnosticSeverity.Error);
            assertThat(codesOf(tableErrDiags)).contains(
                    "UNEXPECTED_TABLE",
                    "UNEXPECTED_DOCSTRING",
                    "ROW_NOT_CLOSED",
                    "ARGUMENT_REPEATED",
                    "ARGUMENT_WITHOUT_STEP");

            String metaTagUri = openFixture(server, featuresRoot, "failing/meta-tag-errors.feature");
            List<Diagnostic> metaTagDiags = awaitDiagnostics(client, metaTagUri);
            assertThat(metaTagDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Error);
            assertThat(codesOf(metaTagDiags)).containsExactlyInAnyOrder(
                    "META_TAG_NOT_ALLOWED_HERE",
                    "META_TAG_ATTRIBUTE_MISSING",
                    "META_TAG_UNKNOWN_ATTRIBUTE",
                    "META_TAG_ATTRIBUTE_INVALID",
                    "META_TAG_REPEATED");

            String stepErrorUri = openFixture(server, featuresRoot, "failing/step-errors.feature");
            List<Diagnostic> stepErrorDiags = awaitDiagnostics(client, stepErrorUri);
            assertThat(stepErrorDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Error);
            assertThat(codesOf(stepErrorDiags)).containsExactlyInAnyOrder(
                    "STEP_AMBIGUOUS",
                    "STEP_ARGUMENT_MISMATCH",
                    "STEP_ARGUMENT_MISMATCH");

            String strayBgUri = openFixture(server, featuresRoot,
                    "failing/stray-text-and-rule-background-errors.feature");
            List<Diagnostic> strayBgDiags = awaitDiagnostics(client, strayBgUri);
            assertThat(strayBgDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Error);
            assertThat(codesOf(strayBgDiags)).containsExactlyInAnyOrder(
                    "UNEXPECTED_TEXT",
                    "BACKGROUND_MISPLACED",
                    "BACKGROUND_MISPLACED");

            String moreTagErrUri = openFixture(server, featuresRoot, "failing/more-tag-errors.feature");
            List<Diagnostic> moreTagErrDiags = awaitDiagnostics(client, moreTagErrUri);
            assertThat(moreTagErrDiags).anyMatch(d -> d.getSeverity() == DiagnosticSeverity.Error);
            assertThat(codesOf(moreTagErrDiags)).contains(
                    "NOT_A_TAG",
                    "TAG_TOO_DEEP",
                    "META_TAG_UNKNOWN_ATTRIBUTE");
            Diagnostic typoAttrDiag = moreTagErrDiags.stream()
                    .filter(d -> "META_TAG_UNKNOWN_ATTRIBUTE".equals(d.getCode().getLeft()))
                    .findFirst()
                    .orElseThrow();
            List<Either<Command, CodeAction>> typoAttrActions = server.getTextDocumentService()
                    .codeAction(new CodeActionParams(
                            new TextDocumentIdentifier(moreTagErrUri),
                            typoAttrDiag.getRange(),
                            new CodeActionContext(List.of(typoAttrDiag))))
                    .get(15, TimeUnit.SECONDS);
            assertThat(typoAttrActions).extracting(a -> a.getRight().getTitle())
                    .contains("Rename attribute 'mx' to 'max'");

            String crossMismatchUri = openFixture(server, featuresRoot,
                    "failing/cross-argument-mismatch.feature");
            List<Diagnostic> crossMismatchDiags = awaitDiagnostics(client, crossMismatchUri);
            assertThat(crossMismatchDiags).extracting(Diagnostic::getSeverity)
                    .containsOnly(DiagnosticSeverity.Error);
            assertThat(codesOf(crossMismatchDiags)).containsExactly(
                    "STEP_ARGUMENT_MISMATCH",
                    "STEP_ARGUMENT_MISMATCH",
                    "STEP_ARGUMENT_MISMATCH",
                    "STEP_ARGUMENT_MISMATCH");

            String invalidJsonUri = openFixture(server, featuresRoot,
                    "failing/invalid-docstring-json.feature");
            List<Diagnostic> invalidJsonDiags = awaitDiagnostics(client, invalidJsonUri);
            assertThat(invalidJsonDiags).singleElement().satisfies(diag -> {
                assertThat(diag.getSeverity()).isEqualTo(DiagnosticSeverity.Error);
                assertThat(diag.getCode().getLeft()).isEqualTo("DOCSTRING_INVALID");
            });

            // 4. Live edit (didChange fixes failing document) and didClose clears diagnostics
            server.getTextDocumentService().didChange(new DidChangeTextDocumentParams(
                    new VersionedTextDocumentIdentifier(crossMismatchUri, 2),
                    List.of(new TextDocumentContentChangeEvent("""
                            Feature: Fixed Arguments
                              Scenario: All Valid
                                Then the order is confirmed
                            """))));
            assertThat(awaitDiagnostics(client, crossMismatchUri)).isEmpty();
            server.getTextDocumentService().didClose(
                    new DidCloseTextDocumentParams(new TextDocumentIdentifier(crossMismatchUri)));
            assertThat(awaitDiagnostics(client, crossMismatchUri)).isEmpty();

            // 5. Configuration toggle: strictTags=true flags unknown plain tag @plain in standard-gherkin.feature
            client.diagnostics.clear();
            server.getWorkspaceService().didChangeConfiguration(new DidChangeConfigurationParams(
                    Map.of("pickleflow", Map.of("strictTags", true))));
            List<Diagnostic> strictStandard = awaitDiagnostics(client, standardUri);
            assertThat(codesOf(strictStandard)).containsExactly("META_TAG_UNKNOWN");

            server.shutdown().get(15, TimeUnit.SECONDS);
            server.exit();
            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
            assertThat(listening).isNotNull();
        } finally {
            process.destroyForcibly();
        }
    }

    private static Path copyResource(String resourcePath, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try (InputStream in = LspDistFixturesEndToEndTest.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertThat(in).as("missing classpath resource %s", resourcePath).isNotNull();
            Files.write(target, in.readAllBytes());
        }
        return target;
    }

    private static String openFixture(LanguageServer server, Path featuresRoot, String relative) throws IOException {
        Path dest = copyResource("fixtures/features/" + relative, featuresRoot.resolve(relative));
        String uri = dest.toUri().toString();
        String text = Files.readString(dest, StandardCharsets.UTF_8);
        server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "gherkin", 1, text)));
        return uri;
    }

    private static List<Diagnostic> awaitDiagnostics(RecordingClient client, String uri) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            PublishDiagnosticsParams params = client.diagnostics.poll(1, TimeUnit.SECONDS);
            if (params != null && uri.equals(params.getUri())) {
                return params.getDiagnostics();
            }
        }
        throw new AssertionError("Timed out waiting for diagnostics on " + uri);
    }

    private static List<String> codesOf(List<Diagnostic> diagnostics) {
        return diagnostics.stream()
                .map(d -> d.getCode().getLeft())
                .toList();
    }

    private static String resolveJavaExecutable() {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "java.exe"
                : "java";
        Path candidate = Path.of(System.getProperty("java.home"), "bin", exe);
        return Files.isExecutable(candidate) ? candidate.toString() : exe;
    }
}
