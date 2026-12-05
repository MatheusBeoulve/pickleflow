package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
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
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that a non-PickleFlow / third-party {@link GlueProvider} plugs into {@link PickleFlowLanguageServer} cleanly,
 * providing diagnostics, completions, hovers, Go to Definition, collision safety, and reload support.
 */
class CustomGlueProviderTest {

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
    void thirdPartyGlueProviderPowersDiagnosticsCompletionHoverAndDefinition(@TempDir Path root)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        URI stepDefFile = root.resolve("steps.ts").toUri();
        URI tagDefFile = root.resolve("tags.ts").toUri();

        TagType retryTag = new TagType(
                "custom.Retry", "Retry", List.of(), "Retries flaky tests",
                List.of(MetaTarget.SCENARIO), false, "", List.of());
        StepType givenCart = new StepType(
                "ts:cart#items", StepType.Kind.GIVEN, "a cart with {sku}",
                StepType.PatternKind.EXPRESSION,
                List.of(StepType.Parameter.of("sku", "Sku")),
                StepType.Argument.NONE,
                "Seeds a shopping cart", "");
        ParameterTypeSchema skuParam = new ParameterTypeSchema(
                "{sku}", List.of("SKU-\\d+"), 0, "", "Sku", "Product SKU");

        AtomicBoolean reloadUpdated = new AtomicBoolean(false);
        StepType reloadedWhen = new StepType(
                "ts:cart#checkout", StepType.Kind.WHEN, "the user checks out",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE,
                "Checks out the cart", "");

        GlueProvider customTsProvider = new GlueProvider() {
            @Override
            public String id() {
                return "custom-ts";
            }

            @Override
            public int priority() {
                return 50;
            }

            @Override
            public Set<String> watchPatterns() {
                return Set.of("**/*.ts");
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return !context.roots().isEmpty();
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                GherkinVocabulary.Builder builder = GherkinVocabulary.builder()
                        .tagType(retryTag)
                        .parameterType(skuParam)
                        .stepType(givenCart);
                Map<String, SourceLocation> stepLocs;
                if (reloadUpdated.get()) {
                    builder.stepType(reloadedWhen);
                    stepLocs = Map.of(
                            givenCart.id(), new SourceLocation(stepDefFile, 14, 1),
                            reloadedWhen.id(), new SourceLocation(stepDefFile, 28, 3));
                } else {
                    stepLocs = Map.of(givenCart.id(), new SourceLocation(stepDefFile, 14, 1));
                }
                return new GlueSnapshot(
                        builder.build(),
                        stepLocs,
                        Map.of(retryTag.id(), new SourceLocation(tagDefFile, 7, 1)),
                        List.of(),
                        reloadUpdated.get() ? "v2" : "v1");
            }
        };

        // Lower-priority provider collides on tag/step ID and adds one unique step, testing collision safety.
        GlueProvider collidingProvider = new GlueProvider() {
            @Override
            public String id() {
                return "secondary";
            }

            @Override
            public int priority() {
                return 150;
            }

            @Override
            public boolean supports(WorkspaceContext context) {
                return true;
            }

            @Override
            public GlueSnapshot load(WorkspaceContext context) {
                TagType duplicateTag = new TagType(
                        "other.Retry", "Retry", List.of(), "Colliding",
                        List.of(MetaTarget.FEATURE), false, "", List.of());
                StepType duplicateStep = StepType.of("ts:cart#items", StepType.Kind.GIVEN, "colliding");
                StepType uniqueThen = StepType.of("other#ok", StepType.Kind.THEN, "it succeeds");
                GherkinVocabulary vocab = GherkinVocabulary.builder()
                        .tagType(duplicateTag)
                        .stepType(duplicateStep)
                        .stepType(uniqueThen)
                        .build();
                return GlueSnapshot.of(vocab);
            }
        };

        RecordingClient client = new RecordingClient();
        PickleFlowLanguageServer server = new PickleFlowLanguageServer(
                code -> {}, List.of(collidingProvider, customTsProvider));
        LanguageServer remote = connect(server, client);

        InitializeParams init = new InitializeParams();
        init.setCapabilities(new ClientCapabilities());
        init.setWorkspaceFolders(List.of(new WorkspaceFolder(root.toUri().toString(), "ws")));
        remote.initialize(init).get(10, TimeUnit.SECONDS);

        assertThat(server.vocabulary().current().problems())
                .extracting(VocabularyProblem::code)
                .containsExactly(VocabularyProblem.Code.DUPLICATE, VocabularyProblem.Code.DUPLICATE);

        String featureUri = root.resolve("cart.feature").toUri().toString();
        String featureText = """
                # extended: true
                Feature: Cart
                  @Retry
                  Scenario: Checkout
                    Given a cart with SKU-42
                    When the user checks out
                    Then it succeeds
                """;
        remote.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                new TextDocumentItem(featureUri, "gherkin", 1, featureText)));

        PublishDiagnosticsParams firstDiag = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(firstDiag).isNotNull();
        assertThat(firstDiag.getDiagnostics())
                .extracting(Diagnostic::getCode)
                .extracting(Either::getLeft)
                .containsExactly("STEP_UNIMPLEMENTED");

        // Go to Definition on step (line 4, inside "a cart with SKU-42")
        Either<List<? extends Location>, List<? extends LocationLink>> stepDefs = remote.getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(featureUri), new Position(4, 15)))
                .get(10, TimeUnit.SECONDS);
        assertThat(stepDefs.getLeft()).hasSize(1);
        assertThat(stepDefs.getLeft().get(0).getUri()).isEqualTo(stepDefFile.toString());
        assertThat(stepDefs.getLeft().get(0).getRange().getStart().getLine()).isEqualTo(13);

        // Go to Definition on @Retry tag (line 2, col 4)
        Either<List<? extends Location>, List<? extends LocationLink>> tagDefs = remote.getTextDocumentService()
                .definition(new DefinitionParams(new TextDocumentIdentifier(featureUri), new Position(2, 4)))
                .get(10, TimeUnit.SECONDS);
        assertThat(tagDefs.getLeft()).hasSize(1);
        assertThat(tagDefs.getLeft().get(0).getUri()).isEqualTo(tagDefFile.toString());
        assertThat(tagDefs.getLeft().get(0).getRange().getStart().getLine()).isEqualTo(6);

        // Hover on step (line 4, col 15)
        Hover hover = remote.getTextDocumentService()
                .hover(new HoverParams(new TextDocumentIdentifier(featureUri), new Position(4, 15)))
                .get(10, TimeUnit.SECONDS);
        assertThat(hover).isNotNull();
        assertThat(hover.getContents().getRight().getValue()).contains("Seeds a shopping cart");

        // Completion on Given step line (line 4, after "Given ")
        Either<List<CompletionItem>, CompletionList> completion = remote.getTextDocumentService()
                .completion(new CompletionParams(new TextDocumentIdentifier(featureUri), new Position(4, 10)))
                .get(10, TimeUnit.SECONDS);
        assertThat(completion.getLeft())
                .extracting(CompletionItem::getLabel)
                .contains("a cart with {sku}");

        // Trigger reload when a watched .ts file changes: the previously unimplemented When step now resolves.
        reloadUpdated.set(true);
        remote.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(
                List.of(new FileEvent(stepDefFile.toString(), FileChangeType.Changed))));

        PublishDiagnosticsParams reloadedDiag = client.diagnostics.poll(10, TimeUnit.SECONDS);
        assertThat(reloadedDiag).isNotNull();
        assertThat(reloadedDiag.getDiagnostics()).isEmpty();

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
                PickleFlowLanguageServer.serve(server, serverIn, serverOut);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException ignored) {
                // test closed stream
            }
        }, "custom-provider-lsp");
        serving.setDaemon(true);
        serving.start();
        var launcher = LSPLauncher.createClientLauncher(client, clientIn, clientOut);
        Future<Void> listening = launcher.startListening();
        assertThat(listening).isNotDone();
        return launcher.getRemoteProxy();
    }
}
