package io.pickleflow.editor.lsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeLensOptions;
import org.eclipse.lsp4j.CompletionOptions;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions;
import org.eclipse.lsp4j.FileSystemWatcher;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Registration;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.ServerInfo;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.Unregistration;
import org.eclipse.lsp4j.UnregistrationParams;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersOptions;
import org.eclipse.lsp4j.WorkspaceServerCapabilities;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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

    private static final String WATCH_METHOD = "workspace/didChangeWatchedFiles";
    private static final String WATCH_ID = "pickleflow.watchedFiles";

    private final IntConsumer exit;
    private final OpenDocuments documents = new OpenDocuments();
    private final WorkspaceVocabulary vocabulary;
    private final GherkinDocumentService textDocuments;
    private final GherkinWorkspaceService workspace;
    private final Object watchLock = new Object();
    private volatile boolean dynamicWatchRegistration;
    private @Nullable Set<String> registeredWatchPatterns;
    private @Nullable String registeredWatchId;
    private long watchRegistrationSeq;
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
        this.workspace = new GherkinWorkspaceService(vocabulary, textDocuments, this::client, this::syncWatchers);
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
        this.workspace = new GherkinWorkspaceService(vocabulary, textDocuments, this::client, this::syncWatchers);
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
    public static void serve(PickleFlowLanguageServer server, InputStream in, OutputStream out)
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
    public CompletableFuture<InitializeResult> initialize(@Nullable InitializeParams params) {
        InitializeParams effectiveParams = params != null ? params : new InitializeParams();
        List<Path> roots = extractRoots(effectiveParams);
        Map<String, String> options = extractOptions(effectiveParams.getInitializationOptions());
        this.dynamicWatchRegistration = supportsDynamicWatchedFiles(effectiveParams.getCapabilities());
        workspace.setInitOptions(options);
        vocabulary.reload(new WorkspaceContext(roots, options));

        ServerCapabilities capabilities = new ServerCapabilities();
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        CompletionOptions completionOptions = new CompletionOptions(false, List.of("@", "<", "{", "#", " "));
        capabilities.setCompletionProvider(completionOptions);
        capabilities.setHoverProvider(true);
        capabilities.setDocumentFormattingProvider(true);
        capabilities.setCodeActionProvider(true);
        if (!"false".equalsIgnoreCase(options.get("codeLens"))) {
            capabilities.setCodeLensProvider(new CodeLensOptions(false));
        }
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
    public void initialized(@Nullable InitializedParams params) {
        syncWatchers();
    }

    void syncWatchers() {
        LanguageClient activeClient = this.client;
        if (!dynamicWatchRegistration || activeClient == null) {
            return;
        }
        Set<String> desired = vocabulary.activeWatchPatterns();
        synchronized (watchLock) {
            if (desired.equals(registeredWatchPatterns)) {
                return;
            }
            if (registeredWatchId != null) {
                CompletableFuture<Void> unregistered = activeClient.unregisterCapability(
                        new UnregistrationParams(List.of(new Unregistration(registeredWatchId, WATCH_METHOD))));
                if (unregistered != null) {
                    unregistered.exceptionally(ignored -> null);
                }
                registeredWatchId = null;
            }
            if (desired.isEmpty()) {
                registeredWatchPatterns = Set.of();
                return;
            }
            List<FileSystemWatcher> watchers = new ArrayList<>(desired.size());
            for (String glob : desired) {
                watchers.add(new FileSystemWatcher(Either.forLeft(glob)));
            }
            watchRegistrationSeq++;
            String nextId = WATCH_ID + "." + watchRegistrationSeq;
            Registration registration = new Registration(
                    nextId,
                    WATCH_METHOD,
                    new DidChangeWatchedFilesRegistrationOptions(watchers));
            CompletableFuture<Void> registered = activeClient.registerCapability(
                    new RegistrationParams(List.of(registration)));
            if (registered != null) {
                registered.exceptionally(ignored -> null);
            }
            registeredWatchId = nextId;
            registeredWatchPatterns = desired;
        }
    }

    @Override
    public CompletableFuture<Object> shutdown() {
        shutDown = true;
        workspace.close();
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void exit() {
        workspace.close();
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

    static Map<String, String> extractOptions(@Nullable Object raw) {
        if (raw == null) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        if (raw instanceof JsonElement json && json.isJsonObject()) {
            JsonObject obj = json.getAsJsonObject();
            JsonElement nested = obj.get("pickleflow");
            collectJsonOptions(nested != null && nested.isJsonObject() ? nested.getAsJsonObject() : obj, out);
        } else if (raw instanceof Map<?, ?> map) {
            Object nested = map.get("pickleflow");
            Map<?, ?> source = nested instanceof Map<?, ?> sub ? sub : map;
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                if (entry.getKey() instanceof String key && entry.getValue() != null) {
                    String value = scalarString(entry.getValue());
                    if (value != null) {
                        out.put(key, value);
                    }
                }
            }
        }
        return out.isEmpty() ? Map.of() : Map.copyOf(out);
    }

    private static void collectJsonOptions(JsonObject obj, Map<String, String> out) {
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            JsonElement value = entry.getValue();
            if (value == null || value.isJsonNull()) {
                continue;
            }
            if (value.isJsonPrimitive()) {
                JsonPrimitive prim = value.getAsJsonPrimitive();
                out.put(entry.getKey(), prim.getAsString());
            } else if (value.isJsonArray()) {
                String joined = joinJsonArray(value.getAsJsonArray());
                if (joined != null) {
                    out.put(entry.getKey(), joined);
                }
            }
        }
    }

    private static @Nullable String joinJsonArray(JsonArray array) {
        StringBuilder sb = new StringBuilder();
        for (JsonElement element : array) {
            if (element != null && element.isJsonPrimitive()) {
                String s = element.getAsJsonPrimitive().getAsString().strip();
                if (!s.isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append(',');
                    }
                    sb.append(s);
                }
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static @Nullable String scalarString(Object value) {
        return switch (value) {
            case String s -> s;
            case Boolean b -> b.toString();
            case Number n -> n.toString();
            default -> null;
        };
    }

    private static boolean supportsDynamicWatchedFiles(@Nullable ClientCapabilities capabilities) {
        if (capabilities == null) {
            return false;
        }
        WorkspaceClientCapabilities ws = capabilities.getWorkspace();
        if (ws == null) {
            return false;
        }
        DidChangeWatchedFilesCapabilities watched = ws.getDidChangeWatchedFiles();
        return watched != null && Boolean.TRUE.equals(watched.getDynamicRegistration());
    }

    private static List<Path> extractRoots(InitializeParams params) {
        List<Path> roots = new ArrayList<>();
        List<WorkspaceFolder> folders = params.getWorkspaceFolders();
        if (folders != null) {
            for (WorkspaceFolder folder : folders) {
                if (folder == null) {
                    continue;
                }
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
