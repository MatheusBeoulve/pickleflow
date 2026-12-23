package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SyntaxTreeTest {

    private static final GherkinSyntaxParser PARSER = new GherkinSyntaxParser(TestDialects.all());

    @Test
    void syntaxTokenEnforcesBoundsAndSliceEquality() {
        assertThatThrownBy(() -> new SyntaxToken(null, "abc", 0, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SyntaxToken(TokenKind.WORD, null, 0, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SyntaxToken(TokenKind.WORD, "abc", -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SyntaxToken(TokenKind.WORD, "abc", 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SyntaxToken(TokenKind.WORD, "abc", 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SyntaxToken(TokenKind.WORD, "abc", 1, 4))
                .isInstanceOf(IllegalArgumentException.class);

        String a = "prefix @smoke suffix";
        String b = String.valueOf(a.toCharArray());
        SyntaxToken first = new SyntaxToken(TokenKind.TAG, a, 7, 13);
        SyntaxToken second = new SyntaxToken(TokenKind.TAG, b, 7, 13);

        assertThat(first.kind()).isEqualTo(TokenKind.TAG);
        assertThat(first.offset()).isEqualTo(7);
        assertThat(first.end()).isEqualTo(13);
        assertThat(first.length()).isEqualTo(6);
        assertThat(first.text()).isEqualTo("@smoke");
        assertThat(first.toString()).isEqualTo("TAG@7..13");

        assertThat(first).isEqualTo(second);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
        assertThat(first).isNotEqualTo(new SyntaxToken(TokenKind.WORD, b, 7, 13));
        assertThat(first).isNotEqualTo(new SyntaxToken(TokenKind.TAG, b, 7, 12));
        assertThat(first).isNotEqualTo(new SyntaxToken(TokenKind.TAG, "prefix @smokX suffix", 7, 13));
        assertThat(first).isNotEqualTo(new SyntaxToken(TokenKind.TAG, "XXXXXXX@smoke suffix", 6, 12));
    }

    @Test
    void syntaxNodeChildrenAreUnmodifiableAndEmptyNodePreservesOffset() {
        SyntaxNode empty = new SyntaxNode(NodeKind.ATTRIBUTE, List.of(), 17);
        assertThat(empty.children()).isSameAs(List.of());
        assertThat(empty.offset()).isEqualTo(17);
        assertThat(empty.end()).isEqualTo(17);
        assertThat(empty.text()).isEmpty();
        assertThat(empty.nodes()).isEmpty();

        SyntaxToken tok = new SyntaxToken(TokenKind.WORD, "abc", 0, 3);
        SyntaxNode node = new SyntaxNode(NodeKind.TAG, List.of(tok), 0);
        List<SyntaxElement> children = node.children();
        assertThat(children).containsExactly(tok);
        assertThatThrownBy(() -> children.add(tok)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> children.set(0, tok)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> children.remove(0)).isInstanceOf(UnsupportedOperationException.class);
    }

    /** An editor's request can carry a position from before the text changed: queries find nothing there. */
    @Test
    void positionsOutsideTheTextFindNothingButConversionsSayWhy() {
        GherkinLanguage language = GherkinLanguage.standard();
        String text = "Feature: F\n  Scenario Outline: S\n    Given <x>\n    Examples:\n      | x |\n";
        SyntaxTree tree = language.parse(text);
        int lines = tree.lineCount();

        for (int offset : new int[] {-1, text.length() + 1, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThat(tree.tokenAt(offset)).as("tokenAt(%d)", offset).isNull();
            assertThat(tree.nodesAt(offset)).as("nodesAt(%d)", offset).isEmpty();
            assertThat(ScenarioOutlines.at(tree, offset)).as("outline at %d", offset).isEmpty();
            assertThat(TagContext.at(tree, offset)).as("tag at %d", offset).isEmpty();
            assertThat(language.complete(tree, offset)).as("complete(%d)", offset).isEmpty();
            assertThat(language.hover(tree, offset)).as("hover(%d)", offset).isEmpty();
        }
        for (int line : new int[] {0, -1, lines + 1, Integer.MAX_VALUE}) {
            assertThat(Indentation.of(tree, line)).as("indentation of line %d", line).isZero();
            assertThat(Indentation.after(tree, line)).as("indentation after line %d", line).isZero();
            assertThat(DocumentOutline.runTargetAt(tree, line)).as("run target at line %d", line).isEmpty();
        }
        assertThat(ScenarioOutlines.at(tree, text.indexOf("<x>"))).isPresent();

        assertThatThrownBy(() -> tree.lineStart(lines + 1)).isInstanceOf(IndexOutOfBoundsException.class)
                .hasMessage("Line " + (lines + 1) + " is not in the text, which has lines 1 to " + lines);
        assertThatThrownBy(() -> tree.lineText(0)).isInstanceOf(IndexOutOfBoundsException.class)
                .hasMessage("Line 0 is not in the text, which has lines 1 to " + lines);
        assertThatThrownBy(() -> tree.line(-1)).isInstanceOf(IndexOutOfBoundsException.class)
                .hasMessage("Offset -1 is not in the text, which runs from 0 to " + text.length());
        assertThatThrownBy(() -> tree.column(text.length() + 1)).isInstanceOf(IndexOutOfBoundsException.class)
                .hasMessage("Offset " + (text.length() + 1) + " is not in the text, which runs from 0 to "
                        + text.length());
    }

    @Test
    void binarySearchMatchesBruteForceAtEveryOffset() {
        String multi = """
                \uFEFF# extended: true
                @Epic("Pay") @Retry(maxAttempts = 3)
                Feature: Checkout
                  Line one

                  Scenario Outline: S <x>
                    Given step <x>
                      | a | b |
                      | 1 | 2 |
                    Then doc:
                      ```json
                      {"k": "v"}
                      ```
                    Examples:
                      | x |
                      | y |

                # language: pt
                Funcionalidade: Reembolso
                  Cenário: Um
                    Dado ok
                """.replace("\n", "\r\n");

        StringBuilder single = new StringBuilder("Feature: Big\n");
        for (int i = 0; i < 200; i++) {
            single.append("  @tag").append(i).append("\n");
            single.append("  Scenario: S").append(i).append("\n");
            single.append("    Given step ").append(i).append("\n");
        }

        List<String> samples = List.of(
                "",
                multi,
                "# extended: true\n@Foo(a = 1,\nFeature: F\n",
                "# extended: true\n@Foo(1 = 2, a = )\nFeature: F\n",
                "# extended: true\n@Foo(a = 1,",
                single.toString());

        for (String sample : samples) {
            SyntaxTree tree = PARSER.parse(sample);
            for (int offset = 0; offset <= sample.length(); offset++) {
                assertThat(tree.tokenAt(offset))
                        .as("tokenAt(%d) for %s", offset, sample.length() < 100 ? sample : "200 scenarios")
                        .isEqualTo(linearTokenAt(tree, offset));
                assertThat(tree.nodesAt(offset))
                        .as("nodesAt(%d) for %s", offset, sample.length() < 100 ? sample : "200 scenarios")
                        .isEqualTo(linearNodesAt(tree, offset));
            }
        }
    }

    @Test
    void outlineParameterHandlesEdgeCases() {
        assertThat(OutlineParameter.find("")).isEmpty();
        assertThat(OutlineParameter.find("<>")).isEmpty();
        assertThat(OutlineParameter.find("<><a>")).containsExactly(new OutlineParameter("a", 2, 5));
        assertThat(OutlineParameter.find("<<a<b>>")).containsExactly(new OutlineParameter("b", 3, 6));
        assertThat(OutlineParameter.find("<a\nb>")).isEmpty();
        assertThat(OutlineParameter.find("<a\r\nb>")).isEmpty();
        assertThat(OutlineParameter.find("<a\rb>")).containsExactly(new OutlineParameter("a\rb", 0, 5));
    }

    @Test
    void directivesHandleEdgeCases() {
        assertThat(Directives.language("# language: en")).isEqualTo("en");
        assertThat(Directives.language("#   language : pt-BR  ")).isEqualTo("pt-BR");
        assertThat(Directives.language("# Language: en")).isNull();
        assertThat(Directives.language("# language: en extra")).isNull();
        assertThat(Directives.language("# language:")).isNull();
        assertThat(Directives.extended("# EXTENDED: true")).isEqualTo("true");
        assertThat(Directives.extended("# extended: false extra")).isNull();
        assertThat(Directives.language("# normal comment")).isNull();
        assertThat(Directives.extended("# normal comment")).isNull();
    }

    private static @Nullable SyntaxToken linearTokenAt(SyntaxTree tree, int offset) {
        SyntaxNode node = tree.root();
        while (true) {
            SyntaxElement found = linearChildAt(tree, node, offset);
            switch (found) {
                case null -> {
                    return null;
                }
                case SyntaxToken token -> {
                    return token;
                }
                case SyntaxNode inner -> node = inner;
            }
        }
    }

    private static List<SyntaxNode> linearNodesAt(SyntaxTree tree, int offset) {
        List<SyntaxNode> path = new ArrayList<>();
        path.add(tree.root());
        SyntaxNode node = tree.root();
        while (linearChildAt(tree, node, offset) instanceof SyntaxNode inner) {
            path.add(inner);
            node = inner;
        }
        return List.copyOf(path);
    }

    private static @Nullable SyntaxElement linearChildAt(SyntaxTree tree, SyntaxNode node, int offset) {
        List<SyntaxElement> children = node.children();
        for (SyntaxElement child : children) {
            if (offset >= child.offset() && offset < child.end()) {
                return child;
            }
        }
        if (offset == tree.text().length() && !children.isEmpty()) {
            SyntaxElement last = children.get(children.size() - 1);
            return last.end() == offset ? last : null;
        }
        return null;
    }

    @Test
    void columnIsOneBasedEvenAtOffsetZeroWithByteOrderMark() {
        SyntaxTree tree = GherkinLanguage.standard().parse("\uFEFFjust a comment\n");
        assertThat(tree.column(0)).isGreaterThanOrEqualTo(1);
    }
}
