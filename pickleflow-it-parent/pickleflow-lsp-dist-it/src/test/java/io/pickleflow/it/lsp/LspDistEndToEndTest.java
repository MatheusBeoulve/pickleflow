package io.pickleflow.it.lsp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FileSystemWatcher;
import org.eclipse.lsp4j.FoldingRange;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Registration;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.SemanticTokens;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
class LspDistEndToEndTest {

    private static final class RecordingClient implements LanguageClient {

        final BlockingQueue<PublishDiagnosticsParams> diagnostics = new LinkedBlockingQueue<>();
        final BlockingQueue<RegistrationParams> registrations = new LinkedBlockingQueue<>();

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams params) {
            diagnostics.add(params);
        }

        @Override
        public CompletableFuture<Void> registerCapability(RegistrationParams params) {
            registrations.add(params);
            return CompletableFuture.completedFuture(null);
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
    void runsShadedServerOverStdioAgainstCompiledJvmGlueWorkspace(@TempDir Path workspace)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null);

        Path distJar = Path.of(System.getProperty("pickleflow.lsp.dist.jar"));
        assertThat(distJar).exists();

        Path srcRoot = Files.createDirectories(workspace.resolve("src/test/java"));
        Path classesRoot = Files.createDirectories(workspace.resolve("target/test-classes"));
        Path pkgDir = Files.createDirectories(srcRoot.resolve("demo"));

        Path smokeTagFile = pkgDir.resolve("Smoke.java");
        Files.writeString(smokeTagFile, """
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                import io.pickleflow.gherkin.model.tag.MetaTarget;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Retention(RetentionPolicy.RUNTIME)
                @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                public @interface Smoke {}
                """, StandardCharsets.UTF_8);

        Path glueFile = pkgDir.resolve("ShopGlue.java");
        Files.writeString(glueFile, """
                package demo;
                import io.pickleflow.glue.annotation.api.DataTableType;
                import io.pickleflow.glue.annotation.api.DocStringType;
                import io.pickleflow.glue.annotation.api.Given;
                import io.pickleflow.glue.annotation.api.ParameterType;
                import io.pickleflow.glue.annotation.api.When;
                import java.util.List;

                public class ShopGlue {
                    public record Item(String sku) {}

                    @ParameterType(value = "{sku}", regexps = "SKU-\\\\d+")
                    public String sku(String raw) { return raw; }

                    @DataTableType
                    public List<Item> items() { return List.of(); }

                    @DocStringType("json")
                    public String json(String raw) { return raw; }

                    @Given(value = "a stocked item {sku}", description = "Stocks an item")
                    public void stock(String sku) {}

                    @When("the customer buys {sku}")
                    public void buy(String sku) {}
                }
                """, StandardCharsets.UTF_8);

        int compiled = compiler.run(null, null, null,
                "-cp", System.getProperty("java.class.path"),
                "-d", classesRoot.toString(),
                smokeTagFile.toString(), glueFile.toString());
        assertThat(compiled).isZero();

        String javaExe = resolveJavaExecutable();
        Process process = new ProcessBuilder(javaExe, "-jar", distJar.toAbsolutePath().toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();

        RecordingClient client = new RecordingClient();
        var launcher = LSPLauncher.createClientLauncher(client, process.getInputStream(), process.getOutputStream());
        Future<Void> listening = launcher.startListening();
        LanguageServer server = launcher.getRemoteProxy();

        try {
            InitializeParams init = new InitializeParams();
            WorkspaceClientCapabilities wsCaps = new WorkspaceClientCapabilities();
            wsCaps.setDidChangeWatchedFiles(new DidChangeWatchedFilesCapabilities(true));
            ClientCapabilities caps = new ClientCapabilities();
            caps.setWorkspace(wsCaps);
            init.setCapabilities(caps);
            init.setWorkspaceFolders(List.of(new WorkspaceFolder(workspace.toUri().toString(), "demo")));
            init.setInitializationOptions(Map.of(
                    "jvm.classpath", classesRoot.toString(),
                    "jvm.sourcepath", srcRoot.toString()));

            InitializeResult initResult = server.initialize(init).get(15, TimeUnit.SECONDS);
            assertThat(initResult.getServerInfo().getName()).isEqualTo("PickleFlow Language Server");
            assertThat(initResult.getCapabilities().getDefinitionProvider().getLeft()).isTrue();

            server.initialized(new InitializedParams());
            RegistrationParams regParams = client.registrations.poll(15, TimeUnit.SECONDS);
            assertThat(regParams).isNotNull();
            assertThat(watchedGlobs(regParams)).contains("**/*.class", "**/vocabulary.json");

            Path featureFile = Files.createDirectories(workspace.resolve("src/test/resources"))
                    .resolve("shop.feature");
            String featureUri = featureFile.toUri().toString();
            String featureText = """
                    # extended: true
                    @Smoke
                    Feature: Shop
                      @UnknownTag
                      Scenario: Buy
                        Given a stocked item SKU-42
                        When the customer buys SKU-42
                        Then missing step
                    """;
            server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                    new TextDocumentItem(featureUri, "gherkin", 1, featureText)));

            PublishDiagnosticsParams firstDiag = client.diagnostics.poll(15, TimeUnit.SECONDS);
            assertThat(firstDiag).isNotNull();
            assertThat(firstDiag.getDiagnostics())
                    .extracting(Diagnostic::getCode)
                    .extracting(Either::getLeft)
                    .containsExactly("STEP_UNIMPLEMENTED");

            // Definition on matched step resolves to ShopGlue.java#stock line 22 (0-based 21)
            Either<List<? extends Location>, List<? extends LocationLink>> stepDef = server.getTextDocumentService()
                    .definition(new DefinitionParams(new TextDocumentIdentifier(featureUri), new Position(5, 16)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(stepDef.getLeft()).hasSize(1);
            assertThat(stepDef.getLeft().get(0).getUri()).isEqualTo(glueFile.toUri().toString());
            assertThat(stepDef.getLeft().get(0).getRange().getStart().getLine()).isEqualTo(21);

            // Definition on @Smoke resolves to Smoke.java line 9
            Either<List<? extends Location>, List<? extends LocationLink>> tagDef = server.getTextDocumentService()
                    .definition(new DefinitionParams(new TextDocumentIdentifier(featureUri), new Position(1, 3)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(tagDef.getLeft()).hasSize(1);
            assertThat(tagDef.getLeft().get(0).getUri()).isEqualTo(smokeTagFile.toUri().toString());
            assertThat(tagDef.getLeft().get(0).getRange().getStart().getLine()).isEqualTo(8);

            // Hover & completion & formatting & symbols & folding & semanticTokens & codeLens
            Hover hover = server.getTextDocumentService()
                    .hover(new HoverParams(new TextDocumentIdentifier(featureUri), new Position(5, 16)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(hover).isNotNull();
            assertThat(hover.getContents().getRight().getValue()).contains("Stocks an item");

            Either<List<CompletionItem>, CompletionList> comp = server.getTextDocumentService()
                    .completion(new CompletionParams(new TextDocumentIdentifier(featureUri), new Position(5, 12)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(comp.getLeft()).isNotEmpty();

            List<? extends TextEdit> fmt = server.getTextDocumentService()
                    .formatting(new DocumentFormattingParams(
                            new TextDocumentIdentifier(featureUri), new FormattingOptions(2, true)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(fmt).isNotNull();

            List<Either<SymbolInformation, DocumentSymbol>> symbols = server.getTextDocumentService()
                    .documentSymbol(new DocumentSymbolParams(new TextDocumentIdentifier(featureUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(symbols).hasSize(1);

            List<FoldingRange> folds = server.getTextDocumentService()
                    .foldingRange(new FoldingRangeRequestParams(new TextDocumentIdentifier(featureUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(folds).isNotEmpty();

            SemanticTokens tokens = server.getTextDocumentService()
                    .semanticTokensFull(new SemanticTokensParams(new TextDocumentIdentifier(featureUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(tokens.getData()).isNotEmpty();

            List<? extends CodeLens> lenses = server.getTextDocumentService()
                    .codeLens(new CodeLensParams(new TextDocumentIdentifier(featureUri)))
                    .get(15, TimeUnit.SECONDS);
            assertThat(lenses).hasSize(2);

            // Strict tags config change flags @UnknownTag
            server.getWorkspaceService().didChangeConfiguration(new DidChangeConfigurationParams(
                    Map.of("pickleflow", Map.of("strictTags", true))));
            PublishDiagnosticsParams strictDiag = client.diagnostics.poll(15, TimeUnit.SECONDS);
            assertThat(strictDiag).isNotNull();
            assertThat(strictDiag.getDiagnostics())
                    .extracting(Diagnostic::getCode)
                    .extracting(Either::getLeft)
                    .contains("META_TAG_UNKNOWN", "STEP_UNIMPLEMENTED");

            server.shutdown().get(15, TimeUnit.SECONDS);
            server.exit();
            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
            assertThat(listening).isNotNull();
        } finally {
            process.destroyForcibly();
        }
    }

    private static List<String> watchedGlobs(RegistrationParams params) {
        List<String> globs = new ArrayList<>();
        for (Registration reg : params.getRegistrations()) {
            Object raw = reg.getRegisterOptions();
            if (raw instanceof JsonObject obj && obj.has("watchers")) {
                for (JsonElement item : obj.getAsJsonArray("watchers")) {
                    if (item instanceof JsonObject w && w.has("globPattern")) {
                        globs.add(w.get("globPattern").getAsString());
                    }
                }
            } else if (raw instanceof DidChangeWatchedFilesRegistrationOptions opts && opts.getWatchers() != null) {
                for (FileSystemWatcher watcher : opts.getWatchers()) {
                    globs.add(watcher.getGlobPattern().getLeft());
                }
            }
        }
        return globs;
    }

    private static String resolveJavaExecutable() {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "java.exe"
                : "java";
        Path candidate = Path.of(System.getProperty("java.home"), "bin", exe);
        return Files.isExecutable(candidate) ? candidate.toString() : exe;
    }
}
