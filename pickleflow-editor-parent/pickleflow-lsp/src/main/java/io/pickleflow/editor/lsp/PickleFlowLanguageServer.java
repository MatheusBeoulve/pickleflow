package io.pickleflow.editor.lsp;

import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.ServerInfo;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageClientAware;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.jspecify.annotations.Nullable;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.IntConsumer;

/**
 * The Extended Gherkin language server. An editor plugin starts {@link #main(String[])} and talks to it over standard
 * input and output.
 *
 * @since 0.1.0
 */
public final class PickleFlowLanguageServer implements LanguageServer, LanguageClientAware {

    private final IntConsumer exit;
    private final OpenDocuments documents = new OpenDocuments();
    private final GherkinDocumentService textDocuments = new GherkinDocumentService(documents);
    private final GherkinWorkspaceService workspace = new GherkinWorkspaceService();
    private volatile boolean shutDown;
    private volatile @Nullable LanguageClient client;

    /**
     * @param exit what ends the server's process, with the exit code the protocol gives: {@code 0} after a
     *             {@code shutdown} request, {@code 1} without one
     */
    public PickleFlowLanguageServer(IntConsumer exit) {
        this.exit = Objects.requireNonNull(exit, "exit");
    }

    /**
     * Serves one editor over standard input and output until it exits.
     *
     * @param args none are read
     * @throws InterruptedException if the thread is interrupted while serving
     * @throws ExecutionException   if serving fails
     */
    public static void main(String[] args) throws InterruptedException, ExecutionException {
        serve(new PickleFlowLanguageServer(System::exit), System.in, System.out);
    }

    /**
     * Serves one editor over the given streams until the connection closes.
     *
     * @param server the server
     * @param in     what the editor sends
     * @param out    where the server answers
     * @throws InterruptedException if the thread is interrupted while serving
     * @throws ExecutionException   if serving fails
     */
    static void serve(PickleFlowLanguageServer server, InputStream in, OutputStream out)
            throws InterruptedException, ExecutionException {
        var launcher = LSPLauncher.createServerLauncher(server, in, out);
        server.connect(launcher.getRemoteProxy());
        launcher.startListening().get();
    }

    @Override
    public void connect(LanguageClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    @Override
    public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        ServerCapabilities capabilities = new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        return CompletableFuture.completedFuture(
                new InitializeResult(capabilities, new ServerInfo("PickleFlow Language Server")));
    }

    @Override
    public CompletableFuture<Object> shutdown() {
        shutDown = true;
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void exit() {
        exit.accept(shutDown ? 0 : 1);
    }

    @Override
    public TextDocumentService getTextDocumentService() {
        return textDocuments;
    }

    @Override
    public WorkspaceService getWorkspaceService() {
        return workspace;
    }

    /** The text of the documents the editor has open. */
    OpenDocuments documents() {
        return documents;
    }

    /** The editor this server is connected to, if any yet. */
    @Nullable LanguageClient client() {
        return client;
    }
}
