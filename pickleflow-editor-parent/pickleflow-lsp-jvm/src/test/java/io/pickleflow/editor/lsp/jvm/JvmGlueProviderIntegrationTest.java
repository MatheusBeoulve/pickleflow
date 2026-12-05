package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.PickleFlowLanguageServer;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end proof that {@link PickleFlowLanguageServer} discovers {@link JvmGlueProvider} via
 * {@link java.util.ServiceLoader} and serves diagnostics, completion, hover, and Go to Definition against JVM glue.
 */
class JvmGlueProviderIntegrationTest {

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
    void serviceLoaderDiscoversJvmGlueProviderAndNavigatesToJavaSource()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        Path workspaceRoot = Path.of("").toAbsolutePath().normalize();
        RecordingClient client = new RecordingClient();
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {});
        LanguageServer remote = connect(server, client);

        InitializeParams init = new InitializeParams();
        init.setCapabilities(new ClientCapabilities());
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(workspaceRoot.toUri().toString(), "pickleflow-lsp-jvm")));
        remote.initialize(init).get(10, TimeUnit.SECONDS);

        String featureUri = workspaceRoot.resolve("checkout.feature").toUri().toString();
        String featureText = """
                # extended: true
                Feature: Checkout
                  @Fast(timeoutSeconds = 10)
                  Scenario: Pay
                    Given a cart worth 500
                    When the receipt is ready
                    Then everything is settled
                """;
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(featureUri, "gherkin", 1, featureText)));

        PublishDiagnosticsParams published = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(published).isNotNull();
        // Line 6 ("Then everything is settled") is @Deprecated -> STEP_DEPRECATED warning only
        assertThat(published.getDiagnostics())
                .extracting(Diagnostic::getCode)
                .extracting(Either::getLeft)
                .containsExactly("STEP_DEPRECATED");

        // Hover on Given step (line 4, col 15)
        Hover hover = remote.getTextDocumentService()
                .hover(new HoverParams(new TextDocumentIdentifier(featureUri), new Position(4, 15)))
                .get(10, TimeUnit.SECONDS);
        assertThat(hover).isNotNull();
        assertThat(hover.getContents().getRight().getValue()).contains("Initializes cart total");

        // Completion on Given step line (line 4, col 10)
        Either<List<CompletionItem>, CompletionList> completion = remote.getTextDocumentService()
                .completion(new CompletionParams(new TextDocumentIdentifier(featureUri), new Position(4, 10)))
                .get(10, TimeUnit.SECONDS);
        assertThat(completion.getLeft())
                .extracting(CompletionItem::getLabel)
                .contains("a cart worth {cents}");

        // Go to Definition on Given step -> SampleGlue.java
        Either<List<? extends Location>, List<? extends LocationLink>> stepDef = remote.getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(featureUri), new Position(4, 15)))
                .get(10, TimeUnit.SECONDS);
        assertThat(stepDef.getLeft()).hasSize(1);
        assertThat(stepDef.getLeft().get(0).getUri()).endsWith("SampleGlue.java");

        // Go to Definition on @Fast tag -> FastTag.java
        Either<List<? extends Location>, List<? extends LocationLink>> tagDef = remote.getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(featureUri), new Position(2, 4)))
                .get(10, TimeUnit.SECONDS);
        assertThat(tagDef.getLeft()).hasSize(1);
        assertThat(tagDef.getLeft().get(0).getUri()).endsWith("FastTag.java");

        remote.shutdown().get(10, TimeUnit.SECONDS);
        remote.exit();
    }

    private static LanguageServer connect(PickleFlowLanguageServer server, RecordingClient client) throws IOException {
        PipedInputStream serverIn = new PipedInputStream();
        PipedOutputStream clientOut = new PipedOutputStream(serverIn);
        PipedInputStream clientIn = new PipedInputStream();
        PipedOutputStream serverOut = new PipedOutputStream(clientIn);
        Thread serving = new Thread(() -> {
            try {
                var launcher = LSPLauncher.createServerLauncher(server, serverIn, serverOut);
                server.connect(launcher.getRemoteProxy());
                launcher.startListening().get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException ignored) {
                // test closed stream
            }
        }, "jvm-provider-lsp");
        serving.setDaemon(true);
        serving.start();
        var launcher = LSPLauncher.createClientLauncher(client, clientIn, clientOut);
        Future<Void> listening = launcher.startListening();
        assertThat(listening).isNotDone();
        return launcher.getRemoteProxy();
    }
}
