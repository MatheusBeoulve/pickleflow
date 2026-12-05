package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.WorkspaceContext;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersChangeEvent;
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
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Handles workspace events (watched files, workspace folder changes, configuration) by reloading glue. */
final class GherkinWorkspaceService implements WorkspaceService {

    private static final String OPTION_DEBOUNCE_MS = "watchDebounceMs";
    private static final long DEFAULT_DEBOUNCE_MS = 100L;

    private final WorkspaceVocabulary vocabulary;
    private final GherkinDocumentService documentService;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "pickleflow-lsp-reload");
        thread.setDaemon(true);
        return thread;
    });
    private final Object debounceLock = new Object();
    private @Nullable ScheduledFuture<?> pendingReload;

    GherkinWorkspaceService(WorkspaceVocabulary vocabulary, GherkinDocumentService documentService) {
        this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
        this.documentService = Objects.requireNonNull(documentService, "documentService");
    }

    @Override
    public void didChangeConfiguration(DidChangeConfigurationParams params) {
        WorkspaceContext current = vocabulary.context();
        Map<String, String> updatedOptions = new LinkedHashMap<>(current.options());
        updatedOptions.putAll(PickleFlowLanguageServer.extractOptions(params.getSettings()));
        if (vocabulary.reload(new WorkspaceContext(current.roots(), updatedOptions))) {
            documentService.republishAll();
        }
    }

    @Override
    public void didChangeWatchedFiles(DidChangeWatchedFilesParams params) {
        long delayMs = debounceDelayMs(vocabulary.context().options());
        if (delayMs <= 0) {
            reloadAndRepublish();
            return;
        }
        synchronized (debounceLock) {
            if (pendingReload != null) {
                pendingReload.cancel(false);
            }
            pendingReload = scheduler.schedule(this::reloadAndRepublish, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public void didChangeWorkspaceFolders(DidChangeWorkspaceFoldersParams params) {
        WorkspaceContext current = vocabulary.context();
        Set<Path> roots = new LinkedHashSet<>(current.roots());
        WorkspaceFoldersChangeEvent event = params.getEvent();
        if (event != null) {
            if (event.getRemoved() != null) {
                for (WorkspaceFolder folder : event.getRemoved()) {
                    Path path = PickleFlowLanguageServer.uriToPath(folder.getUri());
                    if (path != null) {
                        roots.remove(path);
                    }
                }
            }
            if (event.getAdded() != null) {
                for (WorkspaceFolder folder : event.getAdded()) {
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
        }
        scheduler.shutdownNow();
    }

    private void reloadAndRepublish() {
        if (vocabulary.reload(vocabulary.context())) {
            documentService.republishAll();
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
