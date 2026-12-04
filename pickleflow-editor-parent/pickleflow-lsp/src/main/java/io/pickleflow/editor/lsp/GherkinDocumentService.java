package io.pickleflow.editor.lsp;

import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.services.TextDocumentService;

import java.util.List;
import java.util.Objects;

/** The requests and notifications about feature files: for now, keeping their text as the editor changes it. */
final class GherkinDocumentService implements TextDocumentService {

    private final OpenDocuments documents;

    GherkinDocumentService(OpenDocuments documents) {
        this.documents = Objects.requireNonNull(documents, "documents");
    }

    @Override
    public void didOpen(DidOpenTextDocumentParams params) {
        documents.open(params.getTextDocument().getUri(), params.getTextDocument().getText());
    }

    /** Takes the last change's text: the server asks for full documents, so each change is the whole text. */
    @Override
    public void didChange(DidChangeTextDocumentParams params) {
        List<TextDocumentContentChangeEvent> changes = params.getContentChanges();
        if (!changes.isEmpty()) {
            documents.change(params.getTextDocument().getUri(), changes.get(changes.size() - 1).getText());
        }
    }

    @Override
    public void didClose(DidCloseTextDocumentParams params) {
        documents.close(params.getTextDocument().getUri());
    }

    @Override
    public void didSave(DidSaveTextDocumentParams params) {
        // the text is already current: the editor sent every change before saving
    }
}
