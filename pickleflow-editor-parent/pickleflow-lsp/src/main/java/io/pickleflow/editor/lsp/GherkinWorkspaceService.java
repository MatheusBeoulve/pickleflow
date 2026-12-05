package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.WorkspaceContext;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.MessageType;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersChangeEvent;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Handles workspace events (watched files, workspace folder changes, configuration) by reloading glue. */
final class GherkinWorkspaceService implements WorkspaceService {

    private static final String OPTION_DEBOUNCE_MS = "watchDebounceMs";
    private static final long DEFAULT_DEBOUNCE_MS = 100L;

    private final WorkspaceVocabulary vocabulary;
    private final GherkinDocumentService documentService;
    private final Supplier<@Nullable LanguageClient> clientSupplier;
    private final Runnable watcherSync;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "pickleflow-lsp-reload");
        thread.setDaemon(true);
        return thread;
    });
    private final Object debounceLock = new Object();
    private @Nullable ScheduledFuture<?> pendingReload;
    private volatile Map<String, String> initOptions = Map.of();

    GherkinWorkspaceService(WorkspaceVocabulary vocabulary,
                            GherkinDocumentService documentService,
                            Supplier<@Nullable LanguageClient> clientSupplier,
                            Runnable watcherSync) {
        this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
        this.documentService = Objects.requireNonNull(documentService, "documentService");
        this.clientSupplier = Objects.requireNonNull(clientSupplier, "clientSupplier");
        this.watcherSync = Objects.requireNonNull(watcherSync, "watcherSync");
    }

    void setInitOptions(Map<String, String> options) {
        this.initOptions = Map.copyOf(options);
    }

    @Override
    public void didChangeConfiguration(@Nullable DidChangeConfigurationParams params) {
        if (params == null) {
            return;
        }
        WorkspaceContext current = vocabulary.context();
        Map<String, String> nextConfig = PickleFlowLanguageServer.extractOptions(params.getSettings());
        Map<String, String> effective = new LinkedHashMap<>(initOptions);
        effective.putAll(nextConfig);
        if (vocabulary.reload(new WorkspaceContext(current.roots(), effective))) {
            documentService.republishAll();
        }
        watcherSync.run();
    }

    @Override
    public void didChangeWatchedFiles(@Nullable DidChangeWatchedFilesParams params) {
        if (params == null) {
            return;
        }
        long delayMs = debounceDelayMs(vocabulary.context().options());
        if (delayMs <= 0) {
            reloadAndRepublish();
            return;
        }
        synchronized (debounceLock) {
            if (scheduler.isShutdown()) {
                return;
            }
            if (pendingReload != null) {
                pendingReload.cancel(false);
            }
            try {
                pendingReload = scheduler.schedule(this::reloadAndRepublish, delayMs, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException ignored) {
                // server shut down concurrently
            }
        }
    }

    @Override
    public void didChangeWorkspaceFolders(@Nullable DidChangeWorkspaceFoldersParams params) {
        if (params == null) {
            return;
        }
        WorkspaceContext current = vocabulary.context();
        Set<Path> roots = new LinkedHashSet<>(current.roots());
        WorkspaceFoldersChangeEvent event = params.getEvent();
        if (event != null) {
            if (event.getRemoved() != null) {
                for (WorkspaceFolder folder : event.getRemoved()) {
                    if (folder == null) {
                        continue;
                    }
                    Path path = PickleFlowLanguageServer.uriToPath(folder.getUri());
                    if (path != null) {
                        roots.remove(path);
                    }
                }
            }
            if (event.getAdded() != null) {
                for (WorkspaceFolder folder : event.getAdded()) {
                    if (folder == null) {
                        continue;
                    }
                    Path path = PickleFlowLanguageServer.uriToPath(folder.getUri());
                    if (path != null) {
                        roots.add(path);
                    }
                }
            }
        }
        if (vocabulary.reload(new WorkspaceContext(new ArrayList<>(roots), current.options()))) {
            documentService.republishAll();
        }
    }

    void close() {
        synchronized (debounceLock) {
            if (pendingReload != null) {
                pendingReload.cancel(false);
                pendingReload = null;
            }
            scheduler.shutdownNow();
        }
    }

    private void reloadAndRepublish() {
        try {
            if (vocabulary.reload(vocabulary.context())) {
                documentService.republishAll();
            }
        } catch (RuntimeException e) {
            LanguageClient activeClient = clientSupplier.get();
            if (activeClient != null) {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                activeClient.logMessage(new MessageParams(MessageType.Error, "PickleFlow reload failed: " + msg));
            }
        }
    }

    private static long debounceDelayMs(Map<String, String> options) {
        String raw = options.get(OPTION_DEBOUNCE_MS);
        if (raw == null || raw.isBlank()) {
            return DEFAULT_DEBOUNCE_MS;
        }
        try {
            return Math.max(0L, Long.parseLong(raw.strip()));
        } catch (NumberFormatException ignored) {
            return DEFAULT_DEBOUNCE_MS;
        }
    }
}
