package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.Completions;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.GherkinFormatter;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Hovers;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.eclipse.lsp4j.CodeAction;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionKind;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionItemTag;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.DiagnosticRelatedInformation;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FoldingRange;
import org.eclipse.lsp4j.FoldingRangeKind;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.SymbolKind;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.WorkspaceEdit;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Handles LSP requests and notifications for open Gherkin feature files. */
final class GherkinDocumentService implements TextDocumentService {

    private static final int LOCK_STRIPES = 16;

    private record ParsedDocument(GherkinLanguage language, SyntaxTree tree) {}

    private final OpenDocuments documents;
    private final WorkspaceVocabulary vocabulary;
    private final Supplier<@Nullable LanguageClient> clientSupplier;
    private final Map<String, ParsedDocument> parsed = new ConcurrentHashMap<>();
    private final Object[] uriLocks = new Object[LOCK_STRIPES];

    GherkinDocumentService(OpenDocuments documents,
                           WorkspaceVocabulary vocabulary,
                           Supplier<@Nullable LanguageClient> clientSupplier) {
        this.documents = Objects.requireNonNull(documents, "documents");
        this.vocabulary = Objects.requireNonNull(vocabulary, "vocabulary");
        this.clientSupplier = Objects.requireNonNull(clientSupplier, "clientSupplier");
        for (int i = 0; i < LOCK_STRIPES; i++) {
            uriLocks[i] = new Object();
        }
    }

    @Override
    public void didOpen(@Nullable DidOpenTextDocumentParams params) {
        if (params == null || params.getTextDocument() == null || params.getTextDocument().getUri() == null) {
            return;
        }
        String uri = params.getTextDocument().getUri();
        String text = Objects.requireNonNullElse(params.getTextDocument().getText(), "");
        synchronized (uriLock(uri)) {
            documents.open(uri, text);
            parsed.remove(uri);
            publishDiagnosticsLocked(uri);
        }
    }

    /** Takes the last change's text: the server asks for full documents, so each change is the whole text. */
    @Override
    public void didChange(@Nullable DidChangeTextDocumentParams params) {
        if (params == null || params.getTextDocument() == null || params.getTextDocument().getUri() == null) {
            return;
        }
        List<TextDocumentContentChangeEvent> changes = params.getContentChanges();
        if (changes != null && !changes.isEmpty()) {
            String uri = params.getTextDocument().getUri();
            String text = Objects.requireNonNullElse(changes.get(changes.size() - 1).getText(), "");
            synchronized (uriLock(uri)) {
                documents.change(uri, text);
                parsed.remove(uri);
                publishDiagnosticsLocked(uri);
            }
        }
    }

    @Override
    public void didClose(@Nullable DidCloseTextDocumentParams params) {
        if (params == null || params.getTextDocument() == null || params.getTextDocument().getUri() == null) {
            return;
        }
        String uri = params.getTextDocument().getUri();
        synchronized (uriLock(uri)) {
            documents.close(uri);
            parsed.remove(uri);
            LanguageClient client = clientSupplier.get();
            if (client != null) {
                client.publishDiagnostics(new PublishDiagnosticsParams(uri, List.of()));
            }
        }
    }

    @Override
    public void didSave(DidSaveTextDocumentParams params) {
        // the text is already current: the editor sent every change before saving
    }

    void republishAll() {
        parsed.clear();
        for (String uri : documents.uris()) {
            synchronized (uriLock(uri)) {
                publishDiagnosticsLocked(uri);
            }
        }
    }

    @Override
    public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(
            @Nullable CompletionParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null || params == null || params.getPosition() == null) {
            return CompletableFuture.completedFuture(Either.forLeft(List.of()));
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(Either.forLeft(List.of()));
        }
        int offset = LspPositions.offset(doc.tree(), params.getPosition());
        List<Completions.Item> candidates = doc.language().complete(doc.tree(), offset);
        List<CompletionItem> items = new ArrayList<>(candidates.size());
        for (Completions.Item candidate : candidates) {
            CompletionItem item = new CompletionItem(candidate.label());
            item.setKind(completionKind(candidate.kind()));
            if (!candidate.detail().isEmpty()) {
                item.setDetail(candidate.detail());
            }
            if (!candidate.documentation().isEmpty()) {
                item.setDocumentation(new MarkupContent(MarkupKind.MARKDOWN, candidate.documentation()));
            }
            if (candidate.deprecated()) {
                item.setTags(List.of(CompletionItemTag.Deprecated));
            }
            Range range = LspPositions.range(doc.tree(), candidate.offset(), candidate.end());
            item.setTextEdit(Either.forLeft(new TextEdit(range, candidate.insertText())));
            items.add(item);
        }
        return CompletableFuture.completedFuture(Either.forLeft(items));
    }

    @Override
    public CompletableFuture<Hover> hover(@Nullable HoverParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null || params == null || params.getPosition() == null) {
            return CompletableFuture.completedFuture(null);
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(null);
        }
        int offset = LspPositions.offset(doc.tree(), params.getPosition());
        Optional<Hovers.Hover> hover = doc.language().hover(doc.tree(), offset);
        if (hover.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        Hovers.Hover found = hover.get();
        MarkupContent content = new MarkupContent(MarkupKind.MARKDOWN, found.markdown());
        Range range = LspPositions.range(doc.tree(), found.offset(), found.end());
        return CompletableFuture.completedFuture(new Hover(content, range));
    }

    @Override
    public CompletableFuture<List<? extends TextEdit>> formatting(@Nullable DocumentFormattingParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null || params == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        String original = doc.tree().text();
        GherkinFormatter.Options options = formatterOptions(original, params.getOptions());
        String formatted = doc.language().format(doc.tree(), options);
        if (formatted.equals(original)) {
            return CompletableFuture.completedFuture(List.of());
        }
        Range whole = LspPositions.range(doc.tree(), 0, original.length());
        return CompletableFuture.completedFuture(List.of(new TextEdit(whole, formatted)));
    }

    @Override
    public CompletableFuture<List<Either<Command, CodeAction>>> codeAction(@Nullable CodeActionParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null || params == null || params.getRange() == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        CodeActionContext context = params.getContext();
        if (context != null && !acceptsQuickFix(context.getOnly())) {
            return CompletableFuture.completedFuture(List.of());
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        Range requested = params.getRange();
        List<QuickFixes.Fix> fixes = doc.language().quickFixes(doc.tree());
        List<Either<Command, CodeAction>> actions = new ArrayList<>();
        for (QuickFixes.Fix fix : fixes) {
            Diagnostic diag = fix.diagnostic();
            Range diagRange = LspPositions.range(doc.tree(), diag.offset(), diag.end());
            if (!rangesOverlap(diagRange, requested)) {
                continue;
            }
            List<TextEdit> edits = new ArrayList<>(fix.edits().size());
            for (io.pickleflow.gherkin.syntax.TextEdit edit : fix.edits()) {
                Range editRange = LspPositions.range(doc.tree(), edit.offset(), edit.end());
                edits.add(new TextEdit(editRange, edit.replacement()));
            }
            CodeAction action = new CodeAction(fix.title());
            action.setKind(CodeActionKind.QuickFix);
            action.setIsPreferred(fix.preferred());
            action.setDiagnostics(List.of(toLspDiagnostic(doc.tree(), uri, diag)));
            action.setEdit(new WorkspaceEdit(Map.of(uri, edits)));
            actions.add(Either.forRight(action));
        }
        return CompletableFuture.completedFuture(actions);
    }

    @Override
    public CompletableFuture<List<Either<SymbolInformation, DocumentSymbol>>> documentSymbol(
            @Nullable DocumentSymbolParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        List<DocumentOutline.Symbol> symbols = DocumentOutline.symbols(doc.tree());
        List<Either<SymbolInformation, DocumentSymbol>> result = new ArrayList<>(symbols.size());
        for (DocumentOutline.Symbol symbol : symbols) {
            result.add(Either.forRight(toDocumentSymbol(doc.tree(), symbol)));
        }
        return CompletableFuture.completedFuture(result);
    }

    @Override
    public CompletableFuture<List<FoldingRange>> foldingRange(@Nullable FoldingRangeRequestParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        List<DocumentOutline.Fold> folds = DocumentOutline.folds(doc.tree());
        List<FoldingRange> result = new ArrayList<>(folds.size());
        for (DocumentOutline.Fold fold : folds) {
            int startLine = doc.tree().line(fold.offset()) - 1;
            int endLine = doc.tree().line(fold.end()) - 1;
            if (endLine > startLine) {
                FoldingRange range = new FoldingRange(startLine, endLine);
                range.setKind(fold.kind() == NodeKind.DESCRIPTION
                        ? FoldingRangeKind.Comment
                        : FoldingRangeKind.Region);
                result.add(range);
            }
        }
        return CompletableFuture.completedFuture(result);
    }

    @Override
    public CompletableFuture<org.eclipse.lsp4j.SemanticTokens> semanticTokensFull(
            @Nullable SemanticTokensParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null) {
            return CompletableFuture.completedFuture(new org.eclipse.lsp4j.SemanticTokens(List.of()));
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(new org.eclipse.lsp4j.SemanticTokens(List.of()));
        }
        return CompletableFuture.completedFuture(
                SemanticTokens.encode(doc.tree(), doc.language().highlights(doc.tree())));
    }

    @Override
    public CompletableFuture<List<? extends CodeLens>> codeLens(@Nullable CodeLensParams params) {
        if ("false".equalsIgnoreCase(vocabulary.context().options().get("codeLens"))) {
            return CompletableFuture.completedFuture(List.of());
        }
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        ParsedDocument doc = parsedFor(uri);
        if (doc == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        List<DocumentOutline.RunTarget> targets = DocumentOutline.runTargets(doc.tree());
        List<CodeLens> lenses = new ArrayList<>(targets.size());
        for (DocumentOutline.RunTarget target : targets) {
            Range range = LspPositions.range(doc.tree(), target.offset(), target.end());
            Command command = new Command(
                    "Run " + runTargetLabel(target.kind()),
                    "pickleflow.runTarget",
                    List.of(uri, target.line(), target.kind().name(), target.name()));
            lenses.add(new CodeLens(range, command, null));
        }
        return CompletableFuture.completedFuture(lenses);
    }

    @Override
    public CompletableFuture<Either<List<? extends Location>, List<? extends LocationLink>>> definition(
            @Nullable DefinitionParams params) {
        String uri = params != null ? uriOf(params.getTextDocument()) : null;
        if (uri == null || params == null || params.getPosition() == null) {
            return CompletableFuture.completedFuture(Either.forLeft(List.of()));
        }
        WorkspaceVocabulary.MergedGlue glue = vocabulary.current();
        ParsedDocument doc = parsedFor(uri, glue.language());
        if (doc == null) {
            return CompletableFuture.completedFuture(Either.forLeft(List.of()));
        }
        int offset = LspPositions.offset(doc.tree(), params.getPosition());

        Optional<StepMatcher.Match> matchedStep = doc.language().matchedStepAt(doc.tree(), offset);
        if (matchedStep.isPresent()) {
            SourceLocation loc = glue.stepLocations().get(matchedStep.get().stepType().id());
            if (loc != null) {
                return CompletableFuture.completedFuture(Either.forLeft(List.of(LspPositions.location(loc))));
            }
            return CompletableFuture.completedFuture(Either.forLeft(List.of()));
        }

        SyntaxToken tagToken = tagTokenAt(doc.tree(), offset);
        if (tagToken != null) {
            Optional<TagType> tagType = doc.language().tagType(tagToken.text());
            if (tagType.isPresent()) {
                SourceLocation loc = glue.tagLocations().get(tagType.get().id());
                if (loc != null) {
                    return CompletableFuture.completedFuture(Either.forLeft(List.of(LspPositions.location(loc))));
                }
            }
        }
        return CompletableFuture.completedFuture(Either.forLeft(List.of()));
    }

    private void publishDiagnosticsLocked(String uri) {
        LanguageClient client = clientSupplier.get();
        if (client == null) {
            return;
        }
        ParsedDocument doc = parsedFor(uri, vocabulary.current().language());
        if (doc == null) {
            return;
        }
        List<Diagnostic> found = doc.language().diagnostics(doc.tree());
        List<org.eclipse.lsp4j.Diagnostic> lspDiagnostics = new ArrayList<>(found.size());
        for (Diagnostic diagnostic : found) {
            lspDiagnostics.add(toLspDiagnostic(doc.tree(), uri, diagnostic));
        }
        client.publishDiagnostics(new PublishDiagnosticsParams(uri, lspDiagnostics));
    }

    private static org.eclipse.lsp4j.Diagnostic toLspDiagnostic(SyntaxTree tree, String uri, Diagnostic diagnostic) {
        Range range = LspPositions.range(tree, diagnostic.offset(), diagnostic.end());
        org.eclipse.lsp4j.Diagnostic lspDiag = new org.eclipse.lsp4j.Diagnostic(
                range,
                diagnostic.message(),
                diagnostic.severity() == Diagnostic.Severity.ERROR
                        ? DiagnosticSeverity.Error
                        : DiagnosticSeverity.Warning,
                "pickleflow",
                diagnostic.problem().name());
        if (!diagnostic.related().isEmpty()) {
            List<DiagnosticRelatedInformation> related = new ArrayList<>(diagnostic.related().size());
            for (Diagnostic.Range rel : diagnostic.related()) {
                Range relRange = LspPositions.range(tree, rel.offset(), rel.end());
                related.add(new DiagnosticRelatedInformation(new Location(uri, relRange), diagnostic.message()));
            }
            lspDiag.setRelatedInformation(related);
        }
        return lspDiag;
    }

    private @Nullable ParsedDocument parsedFor(String uri) {
        return parsedFor(uri, vocabulary.current().language());
    }

    private @Nullable ParsedDocument parsedFor(String uri, GherkinLanguage activeLanguage) {
        String text = documents.text(uri);
        if (text == null) {
            return null;
        }
        ParsedDocument cached = parsed.get(uri);
        if (cached != null && cached.language() == activeLanguage && cached.tree().text().equals(text)) {
            return cached;
        }
        SyntaxTree tree = activeLanguage.parse(text);
        ParsedDocument fresh = new ParsedDocument(activeLanguage, tree);
        synchronized (uriLock(uri)) {
            if (text.equals(documents.text(uri))) {
                parsed.put(uri, fresh);
            }
        }
        return fresh;
    }

    private Object uriLock(String uri) {
        return uriLocks[Math.floorMod(uri.hashCode(), LOCK_STRIPES)];
    }

    private static @Nullable String uriOf(@Nullable TextDocumentIdentifier id) {
        return id != null ? id.getUri() : null;
    }

    private static boolean acceptsQuickFix(@Nullable List<String> only) {
        if (only == null || only.isEmpty()) {
            return true;
        }
        for (String kind : only) {
            if (CodeActionKind.QuickFix.equals(kind)
                    || (kind != null && kind.startsWith(CodeActionKind.QuickFix + "."))) {
                return true;
            }
        }
        return false;
    }

    private static GherkinFormatter.Options formatterOptions(String original, @Nullable FormattingOptions clientOptions) {
        GherkinFormatter.Options base = GherkinFormatter.Options.preservingLineSeparator(original);
        if (clientOptions == null) {
            return base;
        }
        String indent = clientOptions.isInsertSpaces()
                ? " ".repeat(Math.max(1, clientOptions.getTabSize()))
                : "\t";
        return base.withIndent(indent);
    }

    private static String runTargetLabel(NodeKind kind) {
        return switch (kind) {
            case FEATURE -> "Feature";
            case RULE -> "Rule";
            case SCENARIO -> "Scenario";
            case EXAMPLES -> "Examples";
            case ROW -> "Example";
            default -> kind.name();
        };
    }

    private static @Nullable SyntaxToken tagTokenAt(SyntaxTree tree, int offset) {
        int length = tree.text().length();
        if (length == 0 || offset < 0 || offset > length) {
            return null;
        }
        if (offset < length) {
            SyntaxToken direct = tree.tokenAt(offset);
            if (direct != null && direct.kind() == TokenKind.TAG
                    && offset >= direct.offset() && offset <= direct.end()) {
                return direct;
            }
        }
        if (offset > 0) {
            SyntaxToken prev = tree.tokenAt(offset - 1);
            if (prev != null && prev.kind() == TokenKind.TAG
                    && offset >= prev.offset() && offset <= prev.end()) {
                return prev;
            }
        }
        return null;
    }

    private static DocumentSymbol toDocumentSymbol(SyntaxTree tree, DocumentOutline.Symbol symbol) {
        Range range = LspPositions.range(tree, symbol.offset(), symbol.end());
        int selStart = Math.max(symbol.offset(), Math.min(symbol.nameOffset(), symbol.end()));
        int selEnd = Math.max(selStart, Math.min(symbol.nameEnd(), symbol.end()));
        Range selection = LspPositions.range(tree, selStart, selEnd);
        String name = symbol.name().isEmpty() ? symbol.keyword() : symbol.name();
        DocumentSymbol out = new DocumentSymbol(name, symbolKind(symbol.kind()), range, selection);
        if (symbol.kind() != NodeKind.TAG && !symbol.name().isEmpty()) {
            out.setDetail(symbol.keyword());
        }
        if (!symbol.children().isEmpty()) {
            List<DocumentSymbol> children = new ArrayList<>(symbol.children().size());
            for (DocumentOutline.Symbol child : symbol.children()) {
                children.add(toDocumentSymbol(tree, child));
            }
            out.setChildren(children);
        }
        return out;
    }

    private static SymbolKind symbolKind(NodeKind kind) {
        return switch (kind) {
            case FEATURE -> SymbolKind.Module;
            case RULE -> SymbolKind.Namespace;
            case BACKGROUND -> SymbolKind.Constructor;
            case SCENARIO -> SymbolKind.Method;
            case EXAMPLES -> SymbolKind.Array;
            case TAG -> SymbolKind.Property;
            default -> SymbolKind.Object;
        };
    }

    private static CompletionItemKind completionKind(Completions.Kind kind) {
        return switch (kind) {
            case TAG -> CompletionItemKind.Interface;
            case ATTRIBUTE -> CompletionItemKind.Property;
            case VALUE -> CompletionItemKind.Value;
            case PARAMETER, VARIABLE -> CompletionItemKind.Variable;
            case DIRECTIVE, KEYWORD -> CompletionItemKind.Keyword;
            case DOCSTRING_TYPE -> CompletionItemKind.TypeParameter;
            case STEP -> CompletionItemKind.Function;
        };
    }

    private static boolean rangesOverlap(Range a, Range b) {
        return comparePositions(a.getEnd(), b.getStart()) >= 0
                && comparePositions(b.getEnd(), a.getStart()) >= 0;
    }

    private static int comparePositions(Position a, Position b) {
        int lineCmp = Integer.compare(a.getLine(), b.getLine());
        return lineCmp != 0 ? lineCmp : Integer.compare(a.getCharacter(), b.getCharacter());
    }
}
