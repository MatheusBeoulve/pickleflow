package io.pickleflow.editor.intellij;

import com.intellij.psi.tree.IElementType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowDocStringLexerTest {

    record Token(IElementType type, String text) {}

    @Test
    void lexesDocStringsAndCoalescesSurroundingGherkinText() {
        String source = """
                Feature: DocStrings
                  Scenario: Payloads
                    Given json payload:
                      \"\"\"json
                      {"a": 1}
                      \"\"\"
                    And xml payload:
                      ```xml
                      <root/>
                      ```
                """;
        List<Token> tokens = lex(source);
        assertThat(tokens).extracting(Token::type).containsExactly(
                PickleFlowTokenTypes.PLAIN_TEXT,
                PickleFlowTokenTypes.DOC_STRING,
                PickleFlowTokenTypes.PLAIN_TEXT,
                PickleFlowTokenTypes.DOC_STRING,
                PickleFlowTokenTypes.PLAIN_TEXT);
        assertThat(tokens.get(1).text()).startsWith("      \"\"\"json").endsWith("      \"\"\"");
        assertThat(tokens.get(3).text()).startsWith("      ```xml").endsWith("      ```");
    }

    @Test
    void doesNotCloseTripleQuoteDocStringOnFenceWithTrailingTextOrUnclosedEof() {
        String source = """
                Feature: Unclosed
                  Scenario: Still open
                    Given something:
                      \"\"\"json
                      \"\"\"not-a-close
                      {"ok": true}""";
        List<Token> tokens = lex(source);
        assertThat(tokens).extracting(Token::type).containsExactly(
                PickleFlowTokenTypes.PLAIN_TEXT,
                PickleFlowTokenTypes.DOC_STRING);
        assertThat(tokens.get(1).text()).endsWith("{\"ok\": true}");
    }

    private static List<Token> lex(String text) {
        PickleFlowDocStringLexer lexer = new PickleFlowDocStringLexer();
        lexer.start(text, 0, text.length(), 0);
        List<Token> tokens = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            tokens.add(new Token(lexer.getTokenType(), text.substring(lexer.getTokenStart(), lexer.getTokenEnd())));
            lexer.advance();
        }
        return tokens;
    }
}
