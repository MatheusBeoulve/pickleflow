package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class GherkinLexerTest {

    private static final GherkinDialects DIALECTS = TestDialects.all();

    static Stream<String> texts() {
        return Stream.of(
                """
                # extended: true
                @Epic("Payments") @Owner(
                  team = "checkout-core", # who
                  note = "two
                lines", tiers = [1, 2]
                )
                Feature: Checkout
                  As a shopper

                  Background:
                    Given a cart

                  @Retry(maxAttempts = 3) @Issues([{ "1" }, { "2" }])
                  Scenario Outline: Pay <amount>
                    When I pay:
                      ```json
                      {"amount": <amount>}
                      ```
                    Then I see | a \\| b |
                    * done

                    Examples:
                      | amount |
                      | 10     |

                  Rule: Refunds
                    Scenario: Refund
                      Given a "refund" with
                        \"\"\"
                        text
                        \"\"\"
                """,
                "# language: es\nCaracterística: Pago\n  Escenario: Uno\n    Dado un carrito\n",
                "﻿Feature: BOM\r\n  Scenario: CRLF\r\n    Given x\r\n",
                "Feature: broken\n  @open(\n  Scenario: S\n    Given \"\"\"\n never closed\n",
                "@a @b # comment\nFeature: plain\n  Scenario: S\n    | not | closed\n    loose words\n",
                "");
    }

    @ParameterizedTest
    @MethodSource("texts")
    void keepsEveryCharacter(String text) {
        List<SyntaxToken> tokens = new GherkinLexer(DIALECTS).tokens(text);
        assertThat(tokens.stream().map(SyntaxToken::text).collect(Collectors.joining())).isEqualTo(text);
        for (int i = 1; i < tokens.size(); i++) {
            assertThat(tokens.get(i).offset()).isEqualTo(tokens.get(i - 1).end());
        }
    }

    @ParameterizedTest
    @MethodSource("texts")
    void restartsAtAnyTokenWithItsState(String text) {
        GherkinLexer lexer = new GherkinLexer(DIALECTS);
        List<String> whole = read(lexer, text, 0, GherkinLexer.INITIAL_STATE);
        List<int[]> starts = new ArrayList<>();
        lexer.start(text);
        for (; lexer.tokenKind() != null; lexer.advance()) {
            starts.add(new int[]{lexer.tokenStart(), lexer.state()});
        }
        for (int i = 0; i < starts.size(); i++) {
            List<String> restarted = read(lexer, text, starts.get(i)[0], starts.get(i)[1]);
            assertThat(restarted).as("restart at token %d of %s", i, text).isEqualTo(whole.subList(i, whole.size()));
        }
    }

    @Test
    void readsLinesByTheirFirstWord() {
        assertThat(kinds("Feature: Checkout\n  Scenario: Pay\n    Given a cart\n      | a | b |\n")).containsExactly(
                TokenKind.FEATURE_KEYWORD, TokenKind.COLON, TokenKind.WHITESPACE, TokenKind.NAME, TokenKind.NEWLINE,
                TokenKind.WHITESPACE, TokenKind.SCENARIO_KEYWORD, TokenKind.COLON, TokenKind.WHITESPACE, TokenKind.NAME,
                TokenKind.NEWLINE,
                TokenKind.WHITESPACE, TokenKind.GIVEN_KEYWORD, TokenKind.WHITESPACE, TokenKind.STEP_TEXT, TokenKind.NEWLINE,
                TokenKind.WHITESPACE, TokenKind.PIPE, TokenKind.WHITESPACE, TokenKind.CELL, TokenKind.WHITESPACE,
                TokenKind.PIPE, TokenKind.WHITESPACE, TokenKind.CELL, TokenKind.WHITESPACE, TokenKind.PIPE,
                TokenKind.NEWLINE);
    }

    @Test
    void readsAnnotationTagsOnlyInExtendedGherkin() {
        assertThat(kinds("@Retry(3)\nFeature: x\n")).startsWith(TokenKind.TAG, TokenKind.NEWLINE);
        assertThat(kinds("# extended: true\n@Retry(3)\nFeature: x\n")).containsSubsequence(TokenKind.DIRECTIVE,
                TokenKind.TAG, TokenKind.LPAREN, TokenKind.NUMBER, TokenKind.RPAREN, TokenKind.NEWLINE,
                TokenKind.FEATURE_KEYWORD);
    }

    @Test
    void switchesDialectAtTheNextFeature() {
        GherkinLexer lexer = new GherkinLexer(DIALECTS);
        lexer.start("# language: pt\nFuncionalidade: x\n  Cenário: y\n");
        List<GherkinDialect> keywordDialects = new ArrayList<>();
        for (; lexer.tokenKind() != null; lexer.advance()) {
            if (lexer.tokenKind().isHeaderKeyword()) {
                keywordDialects.add(lexer.dialect());
            }
        }
        assertThat(keywordDialects).containsExactly(TestDialects.PORTUGUESE, TestDialects.PORTUGUESE);
    }

    @Test
    void endsAnOpenTagAtAHeader() {
        List<TokenKind> kinds = kinds("# extended: true\n@Owner(\n  team = \"x\"\nFeature: F\n");
        assertThat(kinds).contains(TokenKind.FEATURE_KEYWORD);
    }

    @Test
    void startsInTheInitialStateOnLinesInNoBlock() {
        GherkinLexer lexer = new GherkinLexer(DIALECTS);
        lexer.start("Feature: x\n  Scenario: y\n");
        for (; lexer.tokenKind() != null; lexer.advance()) {
            assertThat(lexer.state()).isEqualTo(GherkinLexer.INITIAL_STATE);
        }
    }

    @Test
    void matchesKeywordsCaseInsensitivelyWhilePreservingSourceText() {
        String english = """
                feature: Checkout
                  background:
                    given a cart
                  rule: Payments
                    scenario: Pay
                      when I pay
                      and it settles
                      but it logs
                      then it completes
                    sCeNaRiO oUtLiNe: Refund <kind>
                      given <kind>
                      examples:
                        | kind |
                        | card |
                """;
        GherkinLanguage language = GherkinLanguage.standard();
        SyntaxTree tree = language.parse(english);
        assertThat(language.diagnostics(tree)).isEmpty();
        assertThat(tree.text()).isEqualTo(english);
        assertThat(kinds(english)).contains(
                TokenKind.FEATURE_KEYWORD, TokenKind.BACKGROUND_KEYWORD, TokenKind.RULE_KEYWORD,
                TokenKind.SCENARIO_KEYWORD, TokenKind.SCENARIO_OUTLINE_KEYWORD, TokenKind.EXAMPLES_KEYWORD,
                TokenKind.GIVEN_KEYWORD, TokenKind.WHEN_KEYWORD, TokenKind.AND_KEYWORD, TokenKind.BUT_KEYWORD,
                TokenKind.THEN_KEYWORD);
        assertThat(new GherkinLexer(DIALECTS).tokens(english).stream()
                .filter(t -> t.kind() == TokenKind.FEATURE_KEYWORD)
                .map(SyntaxToken::text))
                .containsExactly("feature");

        String spanish = "# language: es\ncaracterística: Pago\n  escenario: Uno\n    dado un carrito\n";
        GherkinLanguage multilingual = GherkinLanguage.builder().dialects(DIALECTS).build();
        SyntaxTree spanishTree = multilingual.parse(spanish);
        assertThat(multilingual.diagnostics(spanishTree)).isEmpty();
        assertThat(kinds(spanish)).contains(TokenKind.FEATURE_KEYWORD, TokenKind.SCENARIO_KEYWORD,
                TokenKind.GIVEN_KEYWORD);
    }

    private static List<TokenKind> kinds(String text) {
        return new GherkinLexer(DIALECTS).tokens(text).stream().map(SyntaxToken::kind).toList();
    }

    private static List<String> read(GherkinLexer lexer, String text, int start, int state) {
        List<String> tokens = new ArrayList<>();
        lexer.start(text, start, text.length(), state);
        for (; lexer.tokenKind() != null; lexer.advance()) {
            tokens.add(lexer.tokenKind() + "@" + lexer.tokenStart() + ".." + lexer.tokenEnd() + "#" + lexer.state()
                    + "/" + lexer.dialect().languageCode() + "/" + lexer.extended());
        }
        return tokens;
    }
}
