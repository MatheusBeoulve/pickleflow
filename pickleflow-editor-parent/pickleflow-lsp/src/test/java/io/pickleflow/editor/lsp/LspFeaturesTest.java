package io.pickleflow.editor.lsp;

import com.google.gson.GsonBuilder;
import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
import org.eclipse.lsp4j.FormattingOptions;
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
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class LspFeaturesTest {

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
    void respectsClientFormattingOptionsSpacesAndTabs()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {});
        RecordingClient client = new RecordingClient();
        LanguageServer remote = connect(server, client);
        remote.initialize(basicInit()).get(10, TimeUnit.SECONDS);
        remote.initialized(new InitializedParams());
        assertThat(client.registrations).isEmpty();

        String uri = "file:///project/format.feature";
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "gherkin", 1, "Feature: Format\nScenario: Run\nGiven a step\n")));
        assertThat(client.diagnostics.poll(10, TimeUnit.SECONDS)).isNotNull();

        List<? extends TextEdit> fourSpaces = remote.getTextDocumentService()
                .formatting(new DocumentFormattingParams(new TextDocumentIdentifier(uri), new FormattingOptions(4, true)))
                .get(10, TimeUnit.SECONDS);
        assertThat(fourSpaces).hasSize(1);
        assertThat(fourSpaces.get(0).getNewText())
                .contains("\n    Scenario: Run\n")
                .contains("\n        Given a step\n");

        List<? extends TextEdit> tabs = remote.getTextDocumentService()
                .formatting(new DocumentFormattingParams(new TextDocumentIdentifier(uri), new FormattingOptions(2, false)))
                .get(10, TimeUnit.SECONDS);
        assertThat(tabs).hasSize(1);
        assertThat(tabs.get(0).getNewText())
                .contains("\n\tScenario: Run\n")
                .contains("\n\t\tGiven a step\n");

        remote.shutdown().get(10, TimeUnit.SECONDS);
        remote.exit();
    }

    @Test
    void publishesDiagnosticRelatedInformationAndCodeLenses()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        TagType retry = new TagType(
                "com.example.Retry", "Retry", List.of(), "Retry tag",
                List.of(MetaTarget.SCENARIO), false, "",
                List.of(TagAttribute.of("max", AttributeType.of(AttributeType.Kind.INT), 1)));
        GlueProvider provider = new GlueProvider() {
            @Override
            public String id() {
                return "tag-only";
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                return GlueSnapshot.of(GherkinVocabulary.builder().tagType(retry).build());
            }
        };

        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of(provider));
        RecordingClient client = new RecordingClient();
        LanguageServer remote = connect(server, client);
        InitializeResult initResult = remote.initialize(basicInit()).get(10, TimeUnit.SECONDS);
        assertThat(initResult.getCapabilities().getCodeLensProvider()).isNotNull();

        String uri = "file:///project/outline.feature";
        String text = """
                # extended: true
                Feature: Checkout
                  @Retry(max = 1, max = 2)
                  Scenario Outline: Buy <item>
                    Given <item>

                    Examples:
                      | item |
                      | book |
                      | pen  |
                """;
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "gherkin", 1, text)));

        PublishDiagnosticsParams diags = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(diags).isNotNull();
        Diagnostic duplicateAttr = diags.getDiagnostics().stream()
                .filter(d -> d.getRelatedInformation() != null && !d.getRelatedInformation().isEmpty())
                .findFirst()
                .orElseThrow();
        assertThat(duplicateAttr.getRelatedInformation().get(0).getLocation().getUri()).isEqualTo(uri);

        List<? extends CodeLens> lenses = remote.getTextDocumentService()
                .codeLens(new CodeLensParams(new TextDocumentIdentifier(uri)))
                .get(10, TimeUnit.SECONDS);
        assertThat(lenses).hasSize(5); // Feature, Scenario Outline, Examples, 2 rows
        assertThat(lenses.get(0).getCommand().getCommand()).isEqualTo("pickleflow.runTarget");
        assertThat(lenses.get(0).getCommand().getTitle()).contains("Run");

        remote.shutdown().get(10, TimeUnit.SECONDS);
        remote.exit();
    }

    @Test
    void registersWatchersDynamicallyOnlyWhenSupportedAndAppliesSettingsAndFingerprintCache(@TempDir Path root)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Path customVocab = root.resolve("custom.json");
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .stepType(StepType.of("es#paso", StepType.Kind.GIVEN, "un paso"))
                .build();
        Map<String, Object> rawVocab = Vocabularies.write(vocab);
        String stepsUri = root.resolve("steps.es.ts").toUri().toString();
        rawVocab.put("stepLocations", Map.of("es#paso", Map.of("uri", stepsUri, "line", 9, "column", 5)));
        Files.writeString(customVocab, new GsonBuilder().create().toJson(rawVocab), StandardCharsets.UTF_8);

        AtomicReference<String> fp = new AtomicReference<>("fp-1");
        AtomicInteger loads = new AtomicInteger();
        GlueProvider watchedProvider = new GlueProvider() {
            @Override
            public String id() {
                return "watched";
            }

            @Override
            public Set<String> watchPatterns() {
                return Set.of("**/*.watched");
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                loads.incrementAndGet();
                return new GlueSnapshot(GherkinVocabulary.standard(), Map.of(), Map.of(), List.of(), fp.get());
            }
        };

        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of(watchedProvider));
        RecordingClient client = new RecordingClient();
        LanguageServer remote = connect(server, client);

        InitializeParams init = new InitializeParams();
        WorkspaceClientCapabilities wsCaps = new WorkspaceClientCapabilities();
        wsCaps.setDidChangeWatchedFiles(new DidChangeWatchedFilesCapabilities(true));
        ClientCapabilities caps = new ClientCapabilities();
        caps.setWorkspace(wsCaps);
        init.setCapabilities(caps);
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(root.toUri().toString(), "ws")));
        init.setInitializationOptions(Map.of(
                "strictTags", true,
                "dialects", "builtIn",
                "vocabulary.json", "custom.json"));

        remote.initialize(init).get(10, TimeUnit.SECONDS);
        remote.initialized(new InitializedParams());

        RegistrationParams regParams = client.registrations.poll(10, TimeUnit.SECONDS);
        assertThat(regParams).isNotNull();
        assertThat(regParams.getRegistrations())
                .extracting(Registration::getMethod)
                .containsExactly("workspace/didChangeWatchedFiles");

        String uri = root.resolve("spanish.feature").toUri().toString();
        String text = """
                # language: es
                Característica: Prueba
                  @desconocido
                  Escenario: Uno
                    Dado un paso
                """;
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "gherkin", 1, text)));

        PublishDiagnosticsParams initial = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(initial).isNotNull();
        assertThat(initial.getDiagnostics())
                .extracting(Diagnostic::getCode)
                .extracting(Either::getLeft)
                .containsExactly("META_TAG_UNKNOWN");

        // Rapid burst with unchanged fingerprint: skips republishing diagnostics
        int loadsBefore = loads.get();
        remote.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(
                List.of(new FileEvent(root.resolve("a.watched").toUri().toString(), FileChangeType.Changed))));
        remote.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(
                List.of(new FileEvent(root.resolve("b.watched").toUri().toString(), FileChangeType.Changed))));
        assertThat(client.diagnostics.poll(400, TimeUnit.MILLISECONDS)).isNull();
        assertThat(loads.get()).isGreaterThan(loadsBefore);

        // Toggle strictTags off via didChangeConfiguration -> republishes without META_TAG_UNKNOWN
        remote.getWorkspaceService().didChangeConfiguration(
                new DidChangeConfigurationParams(Map.of("pickleflow", Map.of("strictTags", false))));
        PublishDiagnosticsParams updated = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(updated).isNotNull();
        assertThat(updated.getDiagnostics()).isEmpty();

        // Go to Definition via vocabulary.json stepLocations
        Either<List<? extends Location>, List<? extends LocationLink>> stepDef = remote.getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(uri), new Position(4, 10)))
                .get(10, TimeUnit.SECONDS);
        assertThat(stepDef.getLeft()).hasSize(1);
        assertThat(stepDef.getLeft().get(0).getUri()).isEqualTo(stepsUri);
        assertThat(stepDef.getLeft().get(0).getRange().getStart().getLine()).isEqualTo(8);
        assertThat(stepDef.getLeft().get(0).getRange().getStart().getCharacter()).isEqualTo(4);

        // Changing fingerprint triggers republish on watched file change
        fp.set("fp-2");
        remote.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(
                List.of(new FileEvent(root.resolve("c.watched").toUri().toString(), FileChangeType.Changed))));
        assertThat(client.diagnostics.poll(10, TimeUnit.SECONDS)).isNotNull();

        remote.shutdown().get(10, TimeUnit.SECONDS);
        remote.exit();
    }

    private static InitializeParams basicInit() {
        InitializeParams params = new InitializeParams();
        params.setCapabilities(new ClientCapabilities());
        return params;
    }

    private static LanguageServer connect(PickleFlowLanguageServer server, RecordingClient client) throws IOException {
        PipedInputStream serverIn = new PipedInputStream();
        PipedOutputStream clientOut = new PipedOutputStream(serverIn);
        PipedInputStream clientIn = new PipedInputStream();
        PipedOutputStream serverOut = new PipedOutputStream(clientIn);
        Thread serving = new Thread(() -> {
            try {
                PickleFlowLanguageServer.serve(server, serverIn, serverOut);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException ignored) {
                // test ended connection
            }
        }, "lsp-features-test");
        serving.setDaemon(true);
        serving.start();
        var launcher = LSPLauncher.createClientLauncher(client, clientIn, clientOut);
        Future<Void> listening = launcher.startListening();
        assertThat(listening).isNotDone();
        return launcher.getRemoteProxy();
    }
}
