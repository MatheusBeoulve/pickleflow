package io.pickleflow.editor.lsp;

import com.google.gson.JsonParser;
import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionKind;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.FileSystemWatcher;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.Registration;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.UnregistrationParams;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class LspAuditRegressionTest {

    private static final class RecordingClient implements LanguageClient {

        final List<PublishDiagnosticsParams> diagnostics = new ArrayList<>();
        final List<RegistrationParams> registrations = new ArrayList<>();
        final List<UnregistrationParams> unregistrations = new ArrayList<>();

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
        public CompletableFuture<Void> unregisterCapability(UnregistrationParams params) {
            unregistrations.add(params);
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
    void lowerPriorityProviderCanAddCustomEnglishAliasWhenHigherPriorityUsesStandard() {
        GlueProvider standardProvider = new GlueProvider() {
            @Override
            public String id() {
                return "standard-first";
            }

            @Override
            public int priority() {
                return 10;
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                return GlueSnapshot.EMPTY;
            }
        };
        GlueProvider customEnProvider = new GlueProvider() {
            @Override
            public String id() {
                return "custom-en";
            }

            @Override
            public int priority() {
                return 20;
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                GherkinVocabulary vocab = GherkinVocabulary.builder()
                        .dialects(GherkinDialects.standard().with(GherkinDialect.ENGLISH, "english", "pirate"))
                        .build();
                return GlueSnapshot.of(vocab);
            }
        };

        WorkspaceVocabulary vocab = new WorkspaceVocabulary(List.of(standardProvider, customEnProvider));
        vocab.reload(WorkspaceContext.EMPTY);

        assertThat(vocab.current().language().dialects().find("pirate")).isPresent();
    }

    @Test
    void clearsRemovedConfigOptionsParsesArraysUpdatesWatchersAndRespectsCodeLensOption(@TempDir Path root)
            throws ExecutionException, InterruptedException {
        GlueProvider alpha = simpleProvider("alpha", 10, "**/*.alpha", "alpha#step", "alpha step");
        GlueProvider beta = simpleProvider("beta", 20, "**/*.beta", "beta#step", "beta step");

        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of(alpha, beta));
        RecordingClient client = new RecordingClient();
        server.connect(client);

        InitializeParams init = new InitializeParams();
        WorkspaceClientCapabilities wsCaps = new WorkspaceClientCapabilities();
        wsCaps.setDidChangeWatchedFiles(new DidChangeWatchedFilesCapabilities(true));
        ClientCapabilities caps = new ClientCapabilities();
        caps.setWorkspace(wsCaps);
        init.setCapabilities(caps);
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(root.toUri().toString(), "ws")));
        init.setInitializationOptions(JsonParser.parseString(
                "{\"codeLens\":false,\"disabledProviders\":[\"beta\"]}"));

        InitializeResult result = server.initialize(init).get();
        assertThat(result.getCapabilities().getCodeLensProvider()).isNull();
        assertThat(server.vocabulary().current().language().stepTypes())
                .extracting(StepType::id)
                .containsExactly("alpha#step");

        server.initialized(new InitializedParams());
        assertThat(client.registrations).hasSize(1);
        assertThat(watchedGlobs(client.registrations.get(0))).contains("**/*.alpha").doesNotContain("**/*.beta");
        String firstRegId = client.registrations.get(0).getRegistrations().get(0).getId();

        // Configuration enables strictTags and disables alpha
        server.getWorkspaceService().didChangeConfiguration(new DidChangeConfigurationParams(
                JsonParser.parseString("{\"pickleflow\":{\"strictTags\":true,\"disabledProviders\":[\"alpha\"]}}")));
        assertThat(server.vocabulary().current().language().strictTags()).isTrue();
        assertThat(server.vocabulary().current().language().stepTypes())
                .extracting(StepType::id)
                .containsExactly("beta#step");
        assertThat(client.unregistrations).hasSize(1);
        assertThat(client.unregistrations.get(0).getUnregisterations().get(0).getId()).isEqualTo(firstRegId);
        assertThat(client.registrations).hasSize(2);
        String secondRegId = client.registrations.get(1).getRegistrations().get(0).getId();
        assertThat(secondRegId).isNotEqualTo(firstRegId);
        assertThat(watchedGlobs(client.registrations.get(1))).contains("**/*.beta").doesNotContain("**/*.alpha");

        // Removing strictTags and disabledProviders reverts to defaults / initOptions
        server.getWorkspaceService().didChangeConfiguration(new DidChangeConfigurationParams(
                JsonParser.parseString("{\"pickleflow\":{}}")));
        assertThat(server.vocabulary().current().language().strictTags()).isFalse();
        assertThat(server.vocabulary().current().language().stepTypes())
                .extracting(StepType::id)
                .containsExactly("alpha#step");
        assertThat(client.unregistrations).hasSize(2);
        assertThat(client.unregistrations.get(1).getUnregisterations().get(0).getId()).isEqualTo(secondRegId);
        assertThat(client.registrations).hasSize(3);
        assertThat(client.registrations.get(2).getRegistrations().get(0).getId())
                .isNotEqualTo(firstRegId)
                .isNotEqualTo(secondRegId);

        // Shut down and ensure late didChangeWatchedFiles does not throw RejectedExecutionException
        server.shutdown().get();
        assertThatCode(() -> server.getWorkspaceService().didChangeWatchedFiles(
                new DidChangeWatchedFilesParams(List.of()))).doesNotThrowAnyException();
    }

    @Test
    void filtersCodeActionByOnlyAttachesDiagnosticsAndGuardsNullParams()
            throws ExecutionException, InterruptedException {
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of());
        RecordingClient client = new RecordingClient();
        server.connect(client);

        InitializeParams initWithNullFolderUri = new InitializeParams();
        WorkspaceFolder nullFolder = new WorkspaceFolder();
        initWithNullFolderUri.setWorkspaceFolders(List.of(nullFolder));
        assertThatCode(() -> server.initialize(initWithNullFolderUri).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getWorkspaceService().didChangeWatchedFiles(null)).doesNotThrowAnyException();
        assertThatCode(() -> server.getWorkspaceService().didChangeConfiguration(null)).doesNotThrowAnyException();
        assertThatCode(() -> server.getWorkspaceService().didChangeWorkspaceFolders(null)).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().completion(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().hover(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().formatting(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().documentSymbol(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().foldingRange(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().semanticTokensFull(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().codeLens(null).get()).doesNotThrowAnyException();
        assertThatCode(() -> server.getTextDocumentService().definition(null).get()).doesNotThrowAnyException();

        String uri = "file:///project/actions.feature";
        String text = """
                Feature: Checkout
                  @Retry(max=1)
                  Scenario: Pay
                    Given a cart
                """;
        server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(uri, "gherkin", 1, text)));

        Range diagRange = new Range(new Position(1, 0), new Position(1, 15));
        CodeActionContext orgImportsOnly = new CodeActionContext(List.of(), List.of(CodeActionKind.SourceOrganizeImports));
        List<Either<Command, CodeAction>> ignored = server.getTextDocumentService()
                .codeAction(new CodeActionParams(new TextDocumentIdentifier(uri), diagRange, orgImportsOnly))
                .get();
        assertThat(ignored).isEmpty();

        CodeActionContext quickFixOnly = new CodeActionContext(List.of(), List.of(CodeActionKind.QuickFix));
        List<Either<Command, CodeAction>> fixes = server.getTextDocumentService()
                .codeAction(new CodeActionParams(new TextDocumentIdentifier(uri), diagRange, quickFixOnly))
                .get();
        assertThat(fixes).isNotEmpty();
        assertThat(fixes.get(0).getRight().getDiagnostics()).isNotEmpty();

        server.getTextDocumentService().didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(uri)));
        assertThat(client.diagnostics.get(client.diagnostics.size() - 1).getDiagnostics()).isEmpty();
        server.shutdown().get();
    }

    private static List<String> watchedGlobs(RegistrationParams params) {
        List<String> globs = new ArrayList<>();
        for (Registration reg : params.getRegistrations()) {
            DidChangeWatchedFilesRegistrationOptions opts =
                    (DidChangeWatchedFilesRegistrationOptions) reg.getRegisterOptions();
            for (FileSystemWatcher watcher : opts.getWatchers()) {
                globs.add(watcher.getGlobPattern().getLeft());
            }
        }
        return globs;
    }

    private static GlueProvider simpleProvider(String id, int priority, String watchGlob, String stepId, String pattern) {
        return new GlueProvider() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public int priority() {
                return priority;
            }

            @Override
            public Set<String> watchPatterns() {
                return Set.of(watchGlob);
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                return GlueSnapshot.of(GherkinVocabulary.builder()
                        .stepType(StepType.of(stepId, StepType.Kind.GIVEN, pattern))
                        .build());
            }
        };
    }
}
