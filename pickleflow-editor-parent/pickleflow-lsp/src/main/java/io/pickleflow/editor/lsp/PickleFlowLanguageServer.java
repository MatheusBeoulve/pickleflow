package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import org.eclipse.lsp4j.CompletionOptions;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.ServerInfo;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersOptions;
import org.eclipse.lsp4j.WorkspaceServerCapabilities;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageClientAware;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.jspecify.annotations.Nullable;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
    private final WorkspaceVocabulary vocabulary;
    private final GherkinDocumentService textDocuments;
    private final GherkinWorkspaceService workspace;
    private volatile boolean shutDown;
    private volatile @Nullable LanguageClient client;

    /**
     * Creates a server discovering {@link GlueProvider}s via {@link java.util.ServiceLoader} plus the built-in
     * {@code vocabulary.json} provider.
     *
     * @param exit what ends the server's process, with the exit code the protocol gives: {@code 0} after a
     *             {@code shutdown} request, {@code 1} without one
     */
    public PickleFlowLanguageServer(IntConsumer exit) {
        this.exit = Objects.requireNonNull(exit, "exit");
        this.vocabulary = new WorkspaceVocabulary();
        this.textDocuments = new GherkinDocumentService(documents, vocabulary, this::client);
        this.workspace = new GherkinWorkspaceService(vocabulary, textDocuments);
    }

    /**
     * Creates a server using the supplied {@link GlueProvider}s (in addition to the built-in {@code vocabulary.json}
     * provider).
     *
     * @param exit      what ends the server's process
     * @param providers explicit glue providers to load workspace vocabularies from
     */
    public PickleFlowLanguageServer(IntConsumer exit, List<GlueProvider> providers) {
        this.exit = Objects.requireNonNull(exit, "exit");
        this.vocabulary = new WorkspaceVocabulary(Objects.requireNonNull(providers, "providers"));
        this.textDocuments = new GherkinDocumentService(documents, vocabulary, this::client);
        this.workspace = new GherkinWorkspaceService(vocabulary, textDocuments);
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
        List<Path> roots = extractRoots(params);
        vocabulary.reload(WorkspaceContext.of(roots));

        ServerCapabilities capabilities = new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        CompletionOptions completionOptions = new CompletionOptions(false, List.of("@", "<", "{", "#", " "));
        capabilities.setCompletionProvider(completionOptions);
        capabilities.setHoverProvider(true);
        capabilities.setDocumentFormattingProvider(true);
        capabilities.setCodeActionProvider(true);
        capabilities.setDocumentSymbolProvider(true);
        capabilities.setFoldingRangeProvider(true);
        capabilities.setDefinitionProvider(true);
        capabilities.setSemanticTokensProvider(new SemanticTokensWithRegistrationOptions(SemanticTokens.LEGEND, true));

        WorkspaceFoldersOptions foldersOptions = new WorkspaceFoldersOptions();
        foldersOptions.setSupported(true);
        foldersOptions.setChangeNotifications(true);
        capabilities.setWorkspace(new WorkspaceServerCapabilities(foldersOptions));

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

    /** The active merged workspace vocabulary and declaration index. */
    WorkspaceVocabulary vocabulary() {
        return vocabulary;
    }

    /** The editor this server is connected to, if any yet. */
    @Nullable LanguageClient client() {
        return client;
    }

    private static List<Path> extractRoots(InitializeParams params) {
        List<Path> roots = new ArrayList<>();
        List<WorkspaceFolder> folders = params.getWorkspaceFolders();
        if (folders != null) {
            for (WorkspaceFolder folder : folders) {
                Path path = uriToPath(folder.getUri());
                if (path != null) {
                    roots.add(path);
                }
            }
        }
        if (roots.isEmpty()) {
            @SuppressWarnings("deprecation")
            String rootUri = params.getRootUri();
            if (rootUri != null) {
                Path path = uriToPath(rootUri);
                if (path != null) {
                    roots.add(path);
                }
            }
        }
        return roots;
    }

    static @Nullable Path uriToPath(@Nullable String uri) {
        if (uri == null || uri.isBlank()) {
            return null;
        }
        try {
            URI parsed = URI.create(uri);
            if ("file".equalsIgnoreCase(parsed.getScheme())) {
                return Path.of(parsed);
            }
        } catch (IllegalArgumentException ignored) {
            // ignore non-URI or unsupported schemes
        }
        return null;
    }
}
