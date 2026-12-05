package io.pickleflow.editor.lsp;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FoldingRange;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/** The server as an editor sees it, through the protocol: lifecycle, documents, and Gherkin editor services. */
class PickleFlowLanguageServerTest {

    private static final String URI = "file:///project/checkout.feature";

    /** An editor that captures published diagnostics. */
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
    void startsKeepsTheOpenDocumentsAndExitsCleanlyAfterShutdown()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        CompletableFuture<Integer> exitCode = new CompletableFuture<>();
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(exitCode::complete);
        RecordingClient client = new RecordingClient();
        LanguageServer remote = connect(server, client);

        InitializeResult result = remote.initialize(initializeParams()).get(10, TimeUnit.SECONDS);
        assertThat(result.getCapabilities().getTextDocumentSync().getLeft()).isEqualTo(TextDocumentSyncKind.Full);
        assertThat(result.getCapabilities().getHoverProvider().getLeft()).isTrue();
        assertThat(result.getCapabilities().getDocumentFormattingProvider().getLeft()).isTrue();
        assertThat(result.getCapabilities().getDefinitionProvider().getLeft()).isTrue();
        assertThat(result.getServerInfo().getName()).isEqualTo("PickleFlow Language Server");

        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(URI, "gherkin", 1, "Feature: Checkout\n")));
        PublishDiagnosticsParams openDiag = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(openDiag).isNotNull();
        assertThat(openDiag.getUri()).isEqualTo(URI);

        remote.getTextDocumentService().didChange(new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(URI, 2),
                List.of(new TextDocumentContentChangeEvent("Feature: Card checkout\n"))));
        assertThat(client.diagnostics.poll(10, TimeUnit.SECONDS)).isNotNull();

        assertThat(remote.shutdown().get(10, TimeUnit.SECONDS)).as("shutdown answers after the notifications before it")
                .isNull();
        assertThat(server.documents().text(URI)).isEqualTo("Feature: Card checkout\n");

        remote.getTextDocumentService().didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(URI)));
        PublishDiagnosticsParams closedDiag = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(closedDiag).isNotNull();
        assertThat(closedDiag.getDiagnostics()).isEmpty();

        remote.exit();
        assertThat(exitCode.get(10, TimeUnit.SECONDS)).as("exit after shutdown").isZero();
        assertThat(server.documents().text(URI)).isNull();
        assertThat(server.client()).as("the server talks back to the editor").isNotNull();
    }

    @Test
    void servesFormattingQuickFixesOutlineFoldingAndSemanticTokens()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        CompletableFuture<Integer> exitCode = new CompletableFuture<>();
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(exitCode::complete);
        RecordingClient client = new RecordingClient();
        LanguageServer remote = connect(server, client);
        remote.initialize(initializeParams()).get(10, TimeUnit.SECONDS);

        String text = """
                Feature: Checkout
                @smoke
                Scenario: Pay
                Given a cart
                """;
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(URI, "gherkin", 1, text)));
        assertThat(client.diagnostics.poll(10, TimeUnit.SECONDS)).isNotNull();

        // Formatting indents Scenario and Given
        List<? extends TextEdit> edits = remote.getTextDocumentService()
                .formatting(new DocumentFormattingParams(new TextDocumentIdentifier(URI), new FormattingOptions(2, true)))
                .get(10, TimeUnit.SECONDS);
        assertThat(edits).hasSize(1);
        assertThat(edits.get(0).getNewText()).contains("  Scenario: Pay").contains("    Given a cart");

        // Outline & Folding
        List<Either<SymbolInformation, DocumentSymbol>> symbols = remote.getTextDocumentService()
                .documentSymbol(new DocumentSymbolParams(new TextDocumentIdentifier(URI)))
                .get(10, TimeUnit.SECONDS);
        assertThat(symbols).hasSize(1);
        DocumentSymbol feature = symbols.get(0).getRight();
        assertThat(feature.getName()).isEqualTo("Checkout");
        assertThat(feature.getChildren()).hasSize(1);

        List<FoldingRange> folds = remote.getTextDocumentService()
                .foldingRange(new FoldingRangeRequestParams(new TextDocumentIdentifier(URI)))
                .get(10, TimeUnit.SECONDS);
        assertThat(folds).isNotEmpty();

        // Semantic tokens
        org.eclipse.lsp4j.SemanticTokens tokens = remote.getTextDocumentService()
                .semanticTokensFull(new SemanticTokensParams(new TextDocumentIdentifier(URI)))
                .get(10, TimeUnit.SECONDS);
        assertThat(tokens.getData()).isNotEmpty();
        assertThat(tokens.getData().size() % 5).isZero();

        // Quick fix: @Retry(max=1) without '# extended: true' header offers ADD_EXTENDED_HEADER
        String extendedWithoutHeader = """
                Feature: Checkout
                  @Retry(max=1)
                  Scenario: Pay
                    Given a cart
                """;
        remote.getTextDocumentService().didChange(new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(URI, 2),
                List.of(new TextDocumentContentChangeEvent(extendedWithoutHeader))));
        PublishDiagnosticsParams extDiag = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(extDiag).isNotNull();
        assertThat(extDiag.getDiagnostics()).isNotEmpty();

        List<Either<Command, CodeAction>> actions = remote.getTextDocumentService()
                .codeAction(new CodeActionParams(
                        new TextDocumentIdentifier(URI),
                        new Range(new Position(1, 0), new Position(1, 15)),
                        new CodeActionContext(extDiag.getDiagnostics())))
                .get(10, TimeUnit.SECONDS);
        assertThat(actions).isNotEmpty();
        assertThat(actions.get(0).getRight().getTitle()).contains("# extended: true");

        remote.shutdown().get(10, TimeUnit.SECONDS);
        remote.exit();
        assertThat(exitCode.get(10, TimeUnit.SECONDS)).isZero();
    }

    @Test
    void exitWithoutShutdownFails() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        CompletableFuture<Integer> exitCode = new CompletableFuture<>();
        LanguageServer remote = connect(new PickleFlowLanguageServer(exitCode::complete), new RecordingClient());

        remote.initialize(initializeParams()).get(10, TimeUnit.SECONDS);
        remote.exit();

        assertThat(exitCode.get(10, TimeUnit.SECONDS)).isEqualTo(1);
    }

    private static InitializeParams initializeParams() {
        InitializeParams params = new InitializeParams();
        params.setCapabilities(new ClientCapabilities());
        return params;
    }

    /** Runs the server on one end of a pair of pipes and returns the editor's view of it from the other. */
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
            } catch (ExecutionException e) {
                // the test ended the connection
            }
        }, "language-server");
        serving.setDaemon(true);
        serving.start();
        var launcher = LSPLauncher.createClientLauncher(client, clientIn, clientOut);
        Future<Void> listening = launcher.startListening();
        assertThat(listening).as("the editor listens to the server").isNotDone();
        return launcher.getRemoteProxy();
    }
}
