package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.WorkspaceContext;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersChangeEvent;
import org.eclipse.lsp4j.services.WorkspaceService;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Handles workspace events (watched files, workspace folder changes, configuration) by reloading glue. */
final class GherkinWorkspaceService implements WorkspaceService {

    private final WorkspaceVocabulary vocabulary;
    private final GherkinDocumentService documentService;

    GherkinWorkspaceService(WorkspaceVocabulary vocabulary, GherkinDocumentService documentService) {
        this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
        this.documentService = Objects.requireNonNull(documentService, "documentService");
    }

    @Override
    public void didChangeConfiguration(DidChangeConfigurationParams params) {
        vocabulary.reload(vocabulary.context());
        documentService.republishAll();
    }

    @Override
    public void didChangeWatchedFiles(DidChangeWatchedFilesParams params) {
        vocabulary.reload(vocabulary.context());
        documentService.republishAll();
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
        vocabulary.reload(new WorkspaceContext(new ArrayList<>(roots), current.options()));
        documentService.republishAll();
    }
}
