package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TreeSinkTest {

    private final GherkinSyntaxParser parser = new GherkinSyntaxParser(GherkinDialects.builtIn());

    @Test
    void streamsEmptyAndTriviaOnlyInputs() {
        verifyParse("");
        verifyParse("   \r\n# just a comment\n\t \n");
    }

    @Test
    void matchesTreeAcrossMultiFeatureMultiDialectExtendedDocument() {
        String text = "\uFEFF# extended: true\r\n"
                + "@Epic(\"Payments\") @Retry(maxAttempts = 3, on = [\"a\", 'b'])\r\n"
                + "@Issues([{ \"1\" }, { \"2\" }])\r\n"
                + "@Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = \"LIMITED\" }])\r\n"
                + "Feature: Checkout\r\n"
                + "  Shoppers pay online.\r\n\r\n"
                + "  Background:\r\n"
                + "    Given a cart\r\n\r\n"
                + "  Scenario Outline: Pay <amount>\r\n"
                + "    When I pay <amount>\r\n"
                + "      | card |\r\n"
                + "      | cash |\r\n\r\n"
                + "    Examples:\r\n"
                + "      | amount |\r\n"
                + "      | 10     |\r\n\r\n"
                + "  Rule: Refunds\r\n"
                + "    Scenario: Refund\r\n"
                + "      Then money returns\r\n"
                + "        \"\"\"json\r\n"
                + "        {\"ok\": true}\r\n"
                + "        \"\"\"\r\n\r\n"
                + "# language: es\r\n"
                + "# extended: false\r\n"
                + "@humo\r\n"
                + "Característica: Uno\r\n"
                + "  Escenario: Dos\r\n"
                + "    Dado algo\r\n\r\n"
                + "# language: pt\r\n"
                + "Funcionalidade: Três\r\n";

        MarkerSink sink = verifyParse(text);
        assertThat(sink.dropCount).isZero();
    }

    @Test
    void dropsUnusedSpeculativeMarksAtFileAndFeatureScope() {
        MarkerSink eofTags = verifyParse("@smoke\n");
        assertThat(eofTags.dropCount).isPositive();

        MarkerSink fileStray = verifyParse("@smoke\nloose\n");
        assertThat(fileStray.dropCount).isPositive();

        MarkerSink featureStray = verifyParse("Feature: F\n  @smoke\n  loose\n  @eof\n");
        assertThat(featureStray.dropCount).isPositive();
    }

    @Test
    void emitsOnlyConsolidatedTagErrorsNeverRolledBackDiagnostics() {
        String text = "# extended: true\n@Owner(\n  team = \"x\"\nFeature: F\n  Scenario: S\n";
        MarkerSink sink = verifyParse(text);
        assertThat(sink.diagnostics).extracting(Diagnostic::problem).containsExactly(Problem.TAG_NOT_CLOSED);
    }

    @Test
    void unwindsBalancedNodesOnNestedObjectFailure() {
        String text = "# extended: true\n@Outer(a = [{ b = }], c = 1)\nFeature: F\n  Scenario: S\n    Given ok\n";
        MarkerSink sink = verifyParse(text);
        assertThat(sink.diagnostics).extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);
    }

    @Test
    void deliversOffsetSortedDiagnosticsAcrossDirectivesAndBrokenConstructs() {
        String text = """
                Feature: One
                  Background:
                    Given early
                  Scenario: A
                    Given x
                      | a | b |
                      | only
                  @bad
                  Background:
                    Given late

                # language: xx
                Feature: Two
                  Scenario: B
                    Then doc:
                      ```json
                      {"unclosed": true}
                """;
        MarkerSink sink = verifyParse(text);
        assertThat(sink.diagnostics).extracting(Diagnostic::problem).containsExactly(
                Problem.ROW_NOT_CLOSED,
                Problem.TAGS_ON_BACKGROUND,
                Problem.BACKGROUND_MISPLACED,
                Problem.UNKNOWN_LANGUAGE,
                Problem.DOCSTRING_NOT_CLOSED);
    }

    @Test
    void parseTagsStreamsIdenticalTagTreesAndErrors() {
        for (String text : List.of(
                "",
                "# just a comment\n",
                "@Retry(maxAttempts = 3, on = [\"a\", 'b']) @Issues([{ \"1\" }]) @Meta({ k = v }) # why",
                "@Ok @Bad(x = )")) {
            SyntaxTree expected = parser.parseTags(text);
            MarkerSink sink = new MarkerSink(text);
            parser.parseTags(text, sink);
            SyntaxTree actual = sink.toSyntaxTree();
            assertSameTree(actual, expected);
        }
    }

    @Test
    void forwardsLanguageSinkAndRejectsNullArguments() {
        GherkinLanguage language = GherkinLanguage.builder().dialects(GherkinDialects.builtIn()).build();
        String text = "# language: pt\nFuncionalidade: Pix\n  Cenário: Envia\n    Dado saldo\n";
        MarkerSink sink = new MarkerSink(text);
        language.parse(text, sink);
        assertSameTree(sink.toSyntaxTree(), language.parse(text));

        assertThatThrownBy(() -> parser.parse(null, sink)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parse("Feature: F", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parseTags(null, sink)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> parser.parseTags("@smoke", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> language.parse(null, sink)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> language.parse("Feature: F", null)).isInstanceOf(NullPointerException.class);
    }

    private MarkerSink verifyParse(String text) {
        SyntaxTree expected = parser.parse(text);
        MarkerSink sink = new MarkerSink(text);
        parser.parse(text, sink);
        SyntaxTree actual = sink.toSyntaxTree();
        assertSameTree(actual, expected);
        return sink;
    }

    private static void assertSameTree(SyntaxTree actual, SyntaxTree expected) {
        assertThat(actual.text()).isEqualTo(expected.text());
        assertThat(actual.errors()).isEqualTo(expected.errors());
        assertSameNode(actual, actual.root(), expected, expected.root());
    }

    private static void assertSameNode(SyntaxTree actualTree, SyntaxNode actual,
                                     SyntaxTree expectedTree, SyntaxNode expected) {
        assertThat(actual.kind()).isEqualTo(expected.kind());
        assertThat(actual.offset()).isEqualTo(expected.offset());
        assertThat(actual.end()).isEqualTo(expected.end());
        if (actual.kind() == NodeKind.FEATURE) {
            assertThat(actualTree.dialect(actual)).isEqualTo(expectedTree.dialect(expected));
            assertThat(actualTree.extended(actual)).isEqualTo(expectedTree.extended(expected));
        }
        List<SyntaxElement> actualChildren = actual.children();
        List<SyntaxElement> expectedChildren = expected.children();
        assertThat(actualChildren).hasSameSizeAs(expectedChildren);
        for (int i = 0; i < actualChildren.size(); i++) {
            SyntaxElement ac = actualChildren.get(i);
            SyntaxElement ec = expectedChildren.get(i);
            assertThat(ac.getClass()).isEqualTo(ec.getClass());
            if (ac instanceof SyntaxNode an && ec instanceof SyntaxNode en) {
                assertSameNode(actualTree, an, expectedTree, en);
            } else if (ac instanceof SyntaxToken at && ec instanceof SyntaxToken et) {
                assertThat(at).isEqualTo(et);
                assertThat(at.offset()).isEqualTo(et.offset());
                assertThat(at.end()).isEqualTo(et.end());
            }
        }
    }

    /**
     * Independent PsiBuilder-style marker sink validating every {@link TreeSink} lifecycle invariant without reusing
     * {@link TreeBuilder}.
     */
    private static final class MarkerSink implements TreeSink {

        private static final class Frame {
            final int markerId;
            @Nullable NodeKind kind;
            final List<SyntaxElement> children = new ArrayList<>();
            @Nullable GherkinDialect dialect;
            boolean extended;

            Frame(int markerId, @Nullable NodeKind kind) {
                this.markerId = markerId;
                this.kind = kind;
            }
        }

        private final String source;
        private final Deque<Frame> stack = new ArrayDeque<>();
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        private final IdentityHashMap<SyntaxNode, GherkinDialect> featureDialects = new IdentityHashMap<>();
        private final IdentityHashMap<SyntaxNode, Boolean> featureExtended = new IdentityHashMap<>();

        private @Nullable SyntaxNode root;
        private int position;
        private int nextMarkId = 1;
        private int dropCount;

        MarkerSink(String source) {
            this.source = source;
        }

        @Override
        public void open(NodeKind kind) {
            assertThat(root).isNull();
            if (stack.isEmpty()) {
                assertThat(kind).isEqualTo(NodeKind.FILE);
            } else {
                assertThat(kind).isNotEqualTo(NodeKind.FILE);
            }
            stack.push(new Frame(-1, kind));
        }

        @Override
        public int mark() {
            assertThat(stack).isNotEmpty();
            int id = nextMarkId++;
            stack.push(new Frame(id, null));
            return id;
        }

        @Override
        public void openAt(int mark, NodeKind kind) {
            assertThat(stack).isNotEmpty();
            Frame top = stack.peek();
            assertThat(top.markerId).isEqualTo(mark);
            assertThat(top.kind).isNull();
            assertThat(kind).isNotEqualTo(NodeKind.FILE);
            top.kind = kind;
        }

        @Override
        public void drop(int mark) {
            assertThat(stack).isNotEmpty();
            Frame dropped = stack.pop();
            assertThat(dropped.markerId).isEqualTo(mark);
            assertThat(dropped.kind).isNull();
            assertThat(stack).isNotEmpty();
            stack.peek().children.addAll(dropped.children);
            dropCount++;
        }

        @Override
        public void close() {
            assertThat(stack).isNotEmpty();
            Frame frame = stack.pop();
            assertThat(frame.kind).isNotNull();
            int emptyOffset = stack.isEmpty() ? 0 : position;
            SyntaxNode node = new SyntaxNode(frame.kind, frame.children, emptyOffset);
            if (frame.kind == NodeKind.FEATURE) {
                assertThat(frame.dialect).isNotNull();
                featureDialects.put(node, frame.dialect);
                featureExtended.put(node, frame.extended);
            }
            if (stack.isEmpty()) {
                assertThat(frame.kind).isEqualTo(NodeKind.FILE);
                root = node;
            } else {
                stack.peek().children.add(node);
            }
        }

        @Override
        public void token(SyntaxToken token) {
            assertThat(stack).isNotEmpty();
            assertThat(token.offset()).isEqualTo(position);
            assertThat(token.end()).isGreaterThan(token.offset());
            assertThat(token.text()).isEqualTo(source.substring(token.offset(), token.end()));
            position = token.end();
            stack.peek().children.add(token);
        }

        @Override
        public void featureHeader(GherkinDialect dialect, boolean extended) {
            assertThat(stack).isNotEmpty();
            Frame top = stack.peek();
            assertThat(top.kind).isEqualTo(NodeKind.FEATURE);
            assertThat(top.dialect).isNull();
            top.dialect = dialect;
            top.extended = extended;
        }

        @Override
        public void diagnostic(Diagnostic diagnostic) {
            assertThat(stack).isNotEmpty();
            if (!diagnostics.isEmpty()) {
                assertThat(diagnostic.offset()).isGreaterThanOrEqualTo(diagnostics.get(diagnostics.size() - 1).offset());
            }
            diagnostics.add(diagnostic);
        }

        SyntaxTree toSyntaxTree() {
            assertThat(stack).isEmpty();
            assertThat(position).isEqualTo(source.length());
            assertThat(root).isNotNull();
            return new SyntaxTree(source, root, diagnostics, featureDialects, featureExtended);
        }
    }
}
