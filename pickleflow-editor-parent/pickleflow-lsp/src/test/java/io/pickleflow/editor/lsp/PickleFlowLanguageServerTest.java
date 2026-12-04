package io.pickleflow.editor.lsp;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/** The server as an editor sees it, through the protocol: its lifecycle and the documents it keeps. */
class PickleFlowLanguageServerTest {

    private static final String URI = "file:///project/checkout.feature";

    /** An editor that ignores what the server tells it. */
    private static final class QuietClient implements LanguageClient {

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams diagnostics) {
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
        LanguageServer remote = connect(server);

        InitializeResult result = remote.initialize(initializeParams()).get(10, TimeUnit.SECONDS);
        assertThat(result.getCapabilities().getTextDocumentSync().getLeft()).isEqualTo(TextDocumentSyncKind.Full);
        assertThat(result.getServerInfo().getName()).isEqualTo("PickleFlow Language Server");

        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(URI, "gherkin", 1, "Feature: Checkout\n")));
        remote.getTextDocumentService().didChange(new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(URI, 2),
                List.of(new TextDocumentContentChangeEvent("Feature: Card checkout\n"))));
        assertThat(remote.shutdown().get(10, TimeUnit.SECONDS)).as("shutdown answers after the notifications before it")
                .isNull();
        assertThat(server.documents().text(URI)).isEqualTo("Feature: Card checkout\n");

        remote.getTextDocumentService().didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(URI)));
        remote.exit();
        assertThat(exitCode.get(10, TimeUnit.SECONDS)).as("exit after shutdown").isZero();
        assertThat(server.documents().text(URI)).isNull();
        assertThat(server.client()).as("the server talks back to the editor").isNotNull();
    }

    @Test
    void exitWithoutShutdownFails() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        CompletableFuture<Integer> exitCode = new CompletableFuture<>();
        LanguageServer remote = connect(new PickleFlowLanguageServer(exitCode::complete));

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
    private static LanguageServer connect(PickleFlowLanguageServer server) throws IOException {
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
        var launcher = LSPLauncher.createClientLauncher(new QuietClient(), clientIn, clientOut);
        Future<Void> listening = launcher.startListening();
        assertThat(listening).as("the editor listens to the server").isNotDone();
        return launcher.getRemoteProxy();
    }
}
