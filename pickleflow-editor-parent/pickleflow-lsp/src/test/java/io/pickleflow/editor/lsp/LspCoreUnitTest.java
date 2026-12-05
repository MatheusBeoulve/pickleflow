package io.pickleflow.editor.lsp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CodeActionContext;
import org.eclipse.lsp4j.CodeActionParams;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemTag;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams;
import org.eclipse.lsp4j.DidCloseTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.DidSaveTextDocumentParams;
import org.eclipse.lsp4j.DocumentFormattingParams;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.DocumentSymbolParams;
import org.eclipse.lsp4j.FoldingRangeRequestParams;
import org.eclipse.lsp4j.FormattingOptions;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.SemanticTokenTypes;
import org.eclipse.lsp4j.SemanticTokensParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.SymbolInformation;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersChangeEvent;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class LspCoreUnitTest {

    private static final class CapturingClient implements LanguageClient {

        final List<PublishDiagnosticsParams> diagnostics = new ArrayList<>();
        final List<RegistrationParams> registrations = new ArrayList<>();

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void publishDiagnostics(PublishDiagnosticsParams params) {
            diagnostics.add(params);
        }

        @Override
        public CompletableFuture<Void> registerCapability(RegistrationParams params) {
            registrations.add(params);
            return CompletableFuture.completedFuture(null);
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
    void handlesUnopenedUrisAndEdgeCasesInDocumentService() throws ExecutionException, InterruptedException {
        CapturingClient client = new CapturingClient();
        TagType tagNoLoc = new TagType(
                "t.Smoke", "Smoke", List.of(), "Smoke tag",
                List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
                List.of(TagAttribute.of("mode", AttributeType.enumOf("Mode", List.of("FAST", "FULL")), "FAST")));
        TagType tagDeprecated = new TagType(
                "t.Old", "Old", List.of(), "", List.of(MetaTarget.SCENARIO), false, "use @Smoke", List.of());
        StepType stepNoLoc = new StepType(
                "s.greet", StepType.Kind.GIVEN, "hello {word}", StepType.PatternKind.EXPRESSION,
                List.of(StepType.Parameter.of("name", "String")), StepType.Argument.NONE, "Greets", "deprecated");

        GlueProvider provider = new GlueProvider() {
            @Override
            public String id() {
                return "edge";
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                GherkinVocabulary vocab = GherkinVocabulary.builder()
                        .tagType(tagNoLoc)
                        .tagType(tagDeprecated)
                        .stepType(stepNoLoc)
                        .docStringTypes(List.of("json"))
                        .variable("env", "Target env")
                        .build();
                return GlueSnapshot.of(vocab);
            }
        };

        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of(provider));
        server.connect(client);
        server.initialize(new InitializeParams()).get();
        GherkinDocumentService docs = (GherkinDocumentService) server.getTextDocumentService();

        String missingUri = "file:///missing.feature";
        TextDocumentIdentifier missingId = new TextDocumentIdentifier(missingUri);
        assertThat(docs.completion(new CompletionParams(missingId, new Position(0, 0))).get().getLeft()).isEmpty();
        assertThat(docs.hover(new HoverParams(missingId, new Position(0, 0))).get()).isNull();
        assertThat(docs.formatting(new DocumentFormattingParams(missingId, new FormattingOptions(2, true))).get())
                .isEmpty();
        assertThat(docs.codeAction(new CodeActionParams(missingId, new Range(), new CodeActionContext(List.of())))
                .get()).isEmpty();
        assertThat(docs.documentSymbol(new DocumentSymbolParams(missingId)).get()).isEmpty();
        assertThat(docs.foldingRange(new FoldingRangeRequestParams(missingId)).get()).isEmpty();
        assertThat(docs.semanticTokensFull(new SemanticTokensParams(missingId)).get().getData()).isEmpty();
        assertThat(docs.codeLens(new CodeLensParams(missingId)).get()).isEmpty();
        assertThat(docs.definition(new DefinitionParams(missingId, new Position(0, 0))).get().getLeft()).isEmpty();

        // Open rich document exercising all Highlights.Kind, NodeKind, SymbolKind, and FoldingRangeKind branches
        String richUri = "file:///rich.feature";
        String richText = """
                # language: en
                # extended: true
                # top comment
                @Smoke(mode = FAST)
                Feature: Checkout
                  Feature description line
                  second line

                  Rule: Payments
                    Background:
                      Given hello world

                    @Old
                    Scenario Outline: Pay <kind>
                      Given hello ${env} and #{1 + 2}
                      When unimplemented <kind>
                        | cell |
                      Then another step
                        \"\"\"json
                        {"ok": true}
                        \"\"\"

                      Examples:
                        | kind |
                        | card |
                """;
        docs.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(richUri, "gherkin", 1, richText)));
        // Empty changes & didSave are no-ops
        docs.didChange(new DidChangeTextDocumentParams(new VersionedTextDocumentIdentifier(richUri, 2), List.of()));
        docs.didSave(new DidSaveTextDocumentParams(new TextDocumentIdentifier(richUri)));

        TextDocumentIdentifier richId = new TextDocumentIdentifier(richUri);
        // Hover on comment returns null
        assertThat(docs.hover(new HoverParams(richId, new Position(2, 3))).get()).isNull();
        // Formatting with null options uses defaults and returns edits when changed
        DocumentFormattingParams nullOptionsFmt = new DocumentFormattingParams();
        nullOptionsFmt.setTextDocument(richId);
        assertThat(docs.formatting(nullOptionsFmt).get()).isNotNull();
        // CodeAction outside any diagnostic range returns empty
        assertThat(docs.codeAction(new CodeActionParams(
                richId,
                new Range(new Position(0, 0), new Position(0, 1)),
                new CodeActionContext(List.of()))).get()).isEmpty();

        // Definition on matched step without SourceLocation, unmatched step, known tag without location, unknown tag
        assertThat(docs.definition(new DefinitionParams(richId, new Position(10, 15))).get().getLeft()).isEmpty();
        assertThat(docs.definition(new DefinitionParams(richId, new Position(15, 15))).get().getLeft()).isEmpty();
        assertThat(docs.definition(new DefinitionParams(richId, new Position(3, 2))).get().getLeft()).isEmpty();
        assertThat(docs.definition(new DefinitionParams(richId, new Position(3, 6))).get().getLeft()).isEmpty();
        assertThat(docs.definition(new DefinitionParams(richId, new Position(2, 2))).get().getLeft()).isEmpty();

        // Semantic tokens, document symbols, folding ranges, code lenses
        assertThat(docs.semanticTokensFull(new SemanticTokensParams(richId)).get().getData()).isNotEmpty();
        List<Either<SymbolInformation, DocumentSymbol>> symbols =
                docs.documentSymbol(new DocumentSymbolParams(richId)).get();
        assertThat(symbols).hasSize(1);
        assertThat(docs.foldingRange(new FoldingRangeRequestParams(richId)).get()).isNotEmpty();
        assertThat(docs.codeLens(new CodeLensParams(richId)).get()).hasSize(5);

        // Completions across different contexts (tag, attribute value, variable, outline param, docstring type, step)
        String completionText = """
                # extended: true
                Feature: Complete
                  Scenario Outline: Run <x>
                    Given hello\s
                    When ${e}
                    Then <c>
                    And\s
                      \"\"\"
                      body
                      \"\"\"
                    Examples:
                      | col |
                      | v   |
                """;
        String compUri = "file:///comp.feature";
        docs.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(compUri, "gherkin", 1, completionText)));
        TextDocumentIdentifier compId = new TextDocumentIdentifier(compUri);
        // Step completion includes deprecated tag
        List<CompletionItem> stepItems = docs.completion(new CompletionParams(compId, new Position(3, 15))).get().getLeft();
        assertThat(stepItems).anySatisfy(item -> assertThat(item.getTags()).contains(CompletionItemTag.Deprecated));
        // Variable completion inside ${e}
        assertThat(docs.completion(new CompletionParams(compId, new Position(4, 12))).get().getLeft())
                .extracting(CompletionItem::getLabel).contains("${env}");
        // Outline param completion inside <c>
        assertThat(docs.completion(new CompletionParams(compId, new Position(5, 11))).get().getLeft())
                .extracting(CompletionItem::getLabel).contains("<col>");
        // DocString content type completion after """
        assertThat(docs.completion(new CompletionParams(compId, new Position(7, 9))).get().getLeft())
                .extracting(CompletionItem::getLabel).contains("json");
        // Tag name & attribute value completion
        String tagPrefixUri = "file:///tags.feature";
        docs.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(tagPrefixUri, "gherkin", 1, "# extended: true\nFeature: T\n  @\n")));
        assertThat(docs.completion(new CompletionParams(
                new TextDocumentIdentifier(tagPrefixUri), new Position(2, 3))).get().getLeft())
                .extracting(CompletionItem::getLabel).contains("@Smoke");
        String attrValueUri = "file:///attr-val.feature";
        docs.didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(attrValueUri, "gherkin", 1, "# extended: true\nFeature: T\n  @Smoke(mode = \n")));
        assertThat(docs.completion(new CompletionParams(
                new TextDocumentIdentifier(attrValueUri), new Position(2, 16))).get().getLeft())
                .extracting(CompletionItem::getLabel).contains("FAST");

        // Already formatted document produces empty edit list
        String formattedUri = "file:///formatted.feature";
        String formattedText = "Feature: Clean\n\n  Scenario: One\n    Given a\n";
        docs.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(formattedUri, "gherkin", 1, formattedText)));
        assertThat(docs.formatting(new DocumentFormattingParams(
                new TextDocumentIdentifier(formattedUri), new FormattingOptions(2, true))).get()).isEmpty();

        docs.didClose(new DidCloseTextDocumentParams(new TextDocumentIdentifier(formattedUri)));
        server.shutdown().get();
    }

    @Test
    void testsLspPositionsAndLanguageServerOptionsAndCapabilities(@TempDir Path root)
            throws ExecutionException, InterruptedException {
        SyntaxTree emptyTree = GherkinLanguage.standard().parse("");
        assertThat(LspPositions.offset(emptyTree, new Position(0, 0))).isZero();
        SyntaxTree tree = GherkinLanguage.standard().parse("Feature: A\n  Scenario: B\n");
        assertThat(LspPositions.offset(tree, new Position(-1, -5))).isZero();
        assertThat(LspPositions.offset(tree, new Position(99, 99))).isEqualTo(tree.text().length());

        // Legacy rootUri + invalid/non-file URI + Map/JsonObject option parsing
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of());
        CapturingClient client = new CapturingClient();
        server.connect(client);

        InitializeParams init = new InitializeParams();
        @SuppressWarnings("deprecation")
        String rootUri = root.toUri().toString();
        init.setRootUri(rootUri);
        WorkspaceClientCapabilities ws = new WorkspaceClientCapabilities();
        ClientCapabilities caps = new ClientCapabilities();
        caps.setWorkspace(ws);
        init.setCapabilities(caps);
        init.setInitializationOptions(Map.of(
                "strictTags", true,
                "allowFlags", true,
                "ignoredList", List.of("a")));

        server.initialize(init).get();
        server.initialized(new InitializedParams());
        // dynamicRegistration is null -> no registerCapability sent
        assertThat(client.registrations).isEmpty();
        assertThat(server.vocabulary().current().language().strictTags()).isTrue();

        // extractOptions edge cases
        JsonObject flatJson = JsonParser.parseString("{\"dialects\":\"builtIn\",\"obj\":{}}").getAsJsonObject();
        assertThat(PickleFlowLanguageServer.extractOptions(flatJson)).containsEntry("dialects", "builtIn");
        JsonObject nestedJson = JsonParser.parseString("{\"pickleflow\":{\"strictTags\":\"true\"}}").getAsJsonObject();
        assertThat(PickleFlowLanguageServer.extractOptions(nestedJson)).containsEntry("strictTags", "true");
        assertThat(PickleFlowLanguageServer.extractOptions("not-a-map")).isEmpty();
        assertThat(PickleFlowLanguageServer.uriToPath(null)).isNull();
        assertThat(PickleFlowLanguageServer.uriToPath("http://example.com/a")).isNull();
        assertThat(PickleFlowLanguageServer.uriToPath("not a uri")).isNull();

        AtomicInteger exitCode = new AtomicInteger();
        PickleFlowLanguageServer unshut = new PickleFlowLanguageServer(exitCode::set);
        unshut.exit();
        assertThat(exitCode.get()).isEqualTo(1);
    }

    @Test
    void testsWorkspaceVocabularyMergingCollisionsBrokenProvidersAndWorkspaceFolders(@TempDir Path root)
            throws ExecutionException, InterruptedException {
        GherkinDialect klingon = GherkinDialect.builder("tlh", "Klingon", "tlhIngan")
                .featureKeywords("Qap").scenarioKeywords("lut")
                .givenKeywords("ghu'").whenKeywords("qaSDI'").thenKeywords("vaj")
                .andKeywords("'ej").butKeywords("'ach").build();

        GlueProvider brokenSupports = new GlueProvider() {
            @Override
            public String id() {
                return "broken-supports";
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                throw new IllegalStateException("boom supports");
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                return GlueSnapshot.EMPTY;
            }
        };
        GlueProvider brokenLoad = new GlueProvider() {
            @Override
            public String id() {
                return "broken-load";
            }

            @Override
            public int priority() {
                return 10;
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                throw new IllegalStateException("boom load");
            }
        };
        GlueProvider disabled = new GlueProvider() {
            @Override
            public String id() {
                return "disabled-one";
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                return GlueSnapshot.of(GherkinVocabulary.builder()
                        .stepType(StepType.of("disabled#step", StepType.Kind.GIVEN, "disabled step"))
                        .build());
            }
        };
        GlueProvider primary = new GlueProvider() {
            @Override
            public String id() {
                return "primary";
            }

            @Override
            public int priority() {
                return 20;
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                GherkinVocabulary vocab = GherkinVocabulary.builder()
                        .dialects(GherkinDialects.standard()
                                .with(GherkinDialect.ENGLISH, "en-custom")
                                .with(klingon, "klingon"))
                        .tagType(new TagType("tag.A", "Alpha", List.of(), "", List.of(), false, "", List.of()))
                        .stepType(StepType.of("step.1", StepType.Kind.GIVEN, "first step"))
                        .parameterType(new ParameterTypeSchema("{sku}", List.of("SKU-\\d+"), 0, "", "String", ""))
                        .docStringTypes(List.of("JSON"))
                        .variable("v1", "one")
                        .valueSyntax(ValueSyntax.builder().placeholder("{{", "}}").noExpressions().build())
                        .build();
                return new GlueSnapshot(
                        vocab,
                        Map.of("step.1", SourceLocation.of(URI.create("file:///A.java"), 1)),
                        Map.of("tag.A", SourceLocation.of(URI.create("file:///A.java"), 2)),
                        List.of(),
                        "p1");
            }
        };
        GlueProvider colliding = new GlueProvider() {
            @Override
            public String id() {
                return "colliding";
            }

            @Override
            public int priority() {
                return 30;
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                GherkinVocabulary vocab = GherkinVocabulary.builder()
                        .dialects(GherkinDialects.standard().with(klingon, "klingon"))
                        .tagType(new TagType("tag.A", "Other", List.of(), "", List.of(), false, "", List.of()))
                        .tagType(new TagType("tag.B", "alpha", List.of(), "", List.of(), false, "", List.of()))
                        .stepType(StepType.of("step.1", StepType.Kind.GIVEN, "dup id"))
                        .parameterType(new ParameterTypeSchema("{sku}", List.of(".*"), 0, "", "String", ""))
                        .docStringTypes(List.of("json", "xml"))
                        .variable("v1", "ignored")
                        .variable("v2", "two")
                        .valueSyntax(ValueSyntax.builder().placeholder("[[", "]]").noExpressions().build())
                        .build();
                return GlueSnapshot.of(vocab);
            }
        };

        WorkspaceVocabulary vocab = new WorkspaceVocabulary(
                List.of(brokenSupports, brokenLoad, disabled, primary, colliding));
        assertThat(vocab.watchPatterns()).contains("**/vocabulary.json");

        boolean changed = vocab.reload(new WorkspaceContext(
                List.of(root),
                Map.of("disabledProviders", "disabled-one, ,", "watchDebounceMs", "0")));
        assertThat(changed).isTrue();
        WorkspaceVocabulary.MergedGlue merged = vocab.current();
        assertThat(merged.language().stepTypes()).extracting(StepType::id).containsExactly("step.1");
        assertThat(merged.language().docStringTypes()).containsExactly("JSON", "xml", "application/json");
        assertThat(merged.problems())
                .extracting(VocabularyProblem::code)
                .contains(VocabularyProblem.Code.INVALID, VocabularyProblem.Code.DUPLICATE);

        // Workspace folders + immediate watchDebounceMs=0 + invalid watchDebounceMs fallback
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of(primary));
        CapturingClient client = new CapturingClient();
        server.connect(client);
        InitializeParams init = new InitializeParams();
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(root.toUri().toString(), "r")));
        init.setInitializationOptions(Map.of("watchDebounceMs", "0"));
        server.initialize(init).get();

        Path sub = root.resolve("sub");
        server.getWorkspaceService().didChangeWorkspaceFolders(new DidChangeWorkspaceFoldersParams(
                new WorkspaceFoldersChangeEvent(
                        List.of(new WorkspaceFolder(sub.toUri().toString(), "sub")),
                        List.of(new WorkspaceFolder(root.toUri().toString(), "r")))));
        assertThat(server.vocabulary().context().roots()).containsExactly(sub);

        server.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(List.of()));
        server.getWorkspaceService().didChangeConfiguration(
                new DidChangeConfigurationParams(Map.of("watchDebounceMs", "not-a-number")));
        server.shutdown().get();
    }

    @Test
    void publishesWarningWhenScenarioOutlineHasNoExamples() throws ExecutionException, InterruptedException {
        CapturingClient client = new CapturingClient();
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of());
        server.connect(client);
        server.initialize(new InitializeParams()).get();
        GherkinDocumentService docs = (GherkinDocumentService) server.getTextDocumentService();

        String uri = "file:///outline.feature";
        String feature = """
                Feature: Checkout
                  Scenario Outline: Pay <kind>
                    Given a <kind> cart
                """;
        docs.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "gherkin", 1, feature)));

        assertThat(client.diagnostics).isNotEmpty();
        List<Diagnostic> published = client.diagnostics.get(client.diagnostics.size() - 1).getDiagnostics();
        assertThat(published).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic.getSeverity()).isEqualTo(DiagnosticSeverity.Warning);
            assertThat(diagnostic.getCode().getLeft()).isEqualTo("OUTLINE_WITHOUT_EXAMPLES");
            assertThat(diagnostic.getMessage().getLeft()).isEqualTo("Scenario outline 'Pay <kind>' has no Examples");
        });
        server.shutdown().get();
    }

    @Test
    void encodesPrettySemanticTokenCategoriesAndOmitsPlainStepText() {
        String source = """
                @smoke
                Feature: Checkout
                  Pays the cart total

                  Scenario Outline: Pay <kind>
                    Given a <kind> cart
                    Examples:
                      | kind |
                      | card |
                """;
        GherkinLanguage language = GherkinLanguage.standard();
        SyntaxTree tree = language.parse(source);
        List<Integer> data = SemanticTokens.encode(tree, language.highlights(tree)).getData();
        assertThat(data.size() % 5).isZero();

        String[] lines = source.split("\n", -1);
        record DecodedToken(String text, String type, int modifiers) {}

        List<DecodedToken> decoded = new ArrayList<>();
        int line = 0;
        int col = 0;
        for (int i = 0; i < data.size(); i += 5) {
            int deltaLine = data.get(i);
            int deltaStart = data.get(i + 1);
            int length = data.get(i + 2);
            int typeIndex = data.get(i + 3);
            int modMask = data.get(i + 4);
            line += deltaLine;
            col = deltaLine == 0 ? col + deltaStart : deltaStart;
            String tokenText = lines[line].substring(col, col + length);
            decoded.add(new DecodedToken(tokenText, SemanticTokens.TOKEN_TYPES.get(typeIndex), modMask));
        }

        assertThat(decoded).extracting(DecodedToken::text)
                .doesNotContain("a ", " cart");
        assertThat(decoded).contains(
                new DecodedToken("@smoke", SemanticTokenTypes.Decorator, 0),
                new DecodedToken("Checkout", SemanticTokenTypes.Function, 1),
                new DecodedToken("Pays the cart total", SemanticTokenTypes.Comment, 1 << 1),
                new DecodedToken("<kind>", SemanticTokenTypes.TypeParameter, 0));
    }

    @Test
    void validatesAndFormatsBuiltInJsonDocStrings() throws ExecutionException, InterruptedException {
        CapturingClient client = new CapturingClient();
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(code -> {}, List.of());
        server.connect(client);
        server.initialize(new InitializeParams()).get();
        GherkinDocumentService docs = (GherkinDocumentService) server.getTextDocumentService();

        String badUri = "file:///bad-json.feature";
        String badJson = """
                Feature: JSON Validation
                  Scenario: Invalid JSON
                    Given a payload:
                      \"\"\"json
                      {"broken": [1, 2}
                      \"\"\"
                """;
        docs.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(badUri, "gherkin", 1, badJson)));
        List<Diagnostic> badDiags = client.diagnostics.get(client.diagnostics.size() - 1).getDiagnostics();
        assertThat(badDiags).singleElement().satisfies(diag -> {
            assertThat(diag.getSeverity()).isEqualTo(DiagnosticSeverity.Error);
            assertThat(diag.getCode().getLeft()).isEqualTo("DOCSTRING_INVALID");
        });

        String compactUri = "file:///compact-json.feature";
        String compactJson = """
                Feature: JSON Formatting
                  Scenario: Compact JSON
                    Given a payload:
                      \"\"\"json
                      {"a":1,"b":[true,null]}
                      \"\"\"
                """;
        docs.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(compactUri, "gherkin", 1, compactJson)));
        assertThat(client.diagnostics.get(client.diagnostics.size() - 1).getDiagnostics()).isEmpty();
        List<? extends TextEdit> edits = docs.formatting(
                new DocumentFormattingParams(new TextDocumentIdentifier(compactUri), new FormattingOptions(2, true)))
                .get();
        assertThat(edits).singleElement().satisfies(edit -> assertThat(edit.getNewText()).contains("""
                \"\"\"json
                      {
                        "a": 1,
                        "b": [
                          true,
                          null
                        ]
                      }
                      \"\"\""""));
        server.shutdown().get();
    }
}
