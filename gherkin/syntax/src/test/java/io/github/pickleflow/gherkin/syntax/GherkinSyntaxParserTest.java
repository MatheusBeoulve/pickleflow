package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GherkinSyntaxParserTest {

    private final GherkinSyntaxParser parser = new GherkinSyntaxParser(TestDialects.all());

    @Test
    void theLanguagesAreReadPastAByteOrderMark() {
        assertThat(GherkinSyntaxParser.languages("\uFEFF# language: es\nCaracterística: Pagar\n"))
                .containsExactly("es");
        assertThat(GherkinSyntaxParser.languages("\uFEFF\n# language: pt\n")).containsExactly("pt");
    }

    @Test
    void buildsTheTreeOfAValidText() {
        SyntaxTree tree = parser.parse("""
                @smoke
                Feature: Checkout
                  Shoppers pay.

                  Background:
                    Given a cart

                  Scenario Outline: Pay
                    When I pay <amount>
                      | card |
                    Examples:
                      | amount |
                      | 10     |

                  Rule: Refunds
                    Scenario: Refund
                      Then money returns
                        \"\"\"
                        done
                        \"\"\"
                """);
        assertThat(tree.errors()).isEmpty();
        SyntaxNode feature = only(tree.root().nodes(NodeKind.FEATURE));
        assertThat(feature.nodes()).extracting(SyntaxNode::kind).containsExactly(NodeKind.TAGS, NodeKind.DESCRIPTION,
                NodeKind.BACKGROUND, NodeKind.SCENARIO, NodeKind.RULE);
        SyntaxNode outline = only(feature.nodes(NodeKind.SCENARIO));
        assertThat(outline.nodes()).extracting(SyntaxNode::kind).containsExactly(NodeKind.STEP, NodeKind.EXAMPLES);
        assertThat(only(outline.nodes(NodeKind.STEP)).node(NodeKind.DATA_TABLE)).isNotNull();
        SyntaxNode refund = only(only(feature.nodes(NodeKind.RULE)).nodes(NodeKind.SCENARIO));
        assertThat(only(refund.nodes(NodeKind.STEP)).node(NodeKind.DOC_STRING)).isNotNull();
        assertThat(tree.dialect(feature)).isEqualTo(GherkinDialect.ENGLISH);
    }

    @Test
    void holdsEveryCharacter() {
        String text = "# c\n\n@a\nFeature: x\n  Scenario: y\n    Given z  \n# trailing\n";
        SyntaxTree tree = parser.parse(text);
        assertThat(tree.root().text()).isEqualTo(text);
        assertThat(tree.root().nodes(NodeKind.FEATURE).get(0).offset()).isEqualTo(text.indexOf('@'));
    }

    @Test
    void keepsReadingAfterAnError() {
        SyntaxTree tree = parser.parse("""
                Feature: F
                  Scenario: A
                    Given x
                      | a
                  Scenario: B
                    Given y
                """);
        assertThat(tree.errors()).extracting(Diagnostic::problem).containsExactly(Problem.ROW_NOT_CLOSED);
        assertThat(tree.errors().get(0).message()).isEqualTo("A table row must start and end with '|'");
        assertThat(tree.line(tree.errors().get(0).offset())).isEqualTo(4);
        assertThat(tree.root().nodes(NodeKind.FEATURE).get(0).nodes(NodeKind.SCENARIO)).hasSize(2);
    }

    @Test
    void keepsWhatIsOutOfPlaceInErrorNodes() {
        SyntaxTree tree = parser.parse("Scenario: early\n  Given a\nFeature: F\n  Scenario: S\n    Given b\n    loose\n");
        assertThat(tree.errors()).extracting(Diagnostic::problem, Diagnostic::arguments).containsExactly(
                Tuple.tuple(Problem.UNEXPECTED_HEADER, Map.of("keyword", "scenario")),
                Tuple.tuple(Problem.UNEXPECTED_TEXT, Map.of("text", "loose")));
        assertThat(tree.root().nodes(NodeKind.ERROR).get(0).node(NodeKind.SCENARIO)).isNotNull();
        assertThat(tree.root().nodes(NodeKind.FEATURE).get(0).nodes(NodeKind.SCENARIO)).hasSize(1);
    }

    @Test
    void reportsATagLeftOpenAtItsStartAndReadsOn() {
        SyntaxTree tree = parser.parse("# extended: true\n@Owner(\n  team = \"x\"\nFeature: F\n  Scenario: S\n");
        assertThat(tree.errors()).extracting(Diagnostic::problem).containsExactly(Problem.TAG_NOT_CLOSED);
        assertThat(tree.line(tree.errors().get(0).offset())).isEqualTo(2);
        assertThat(tree.root().nodes(NodeKind.FEATURE)).hasSize(1);
    }

    @Test
    void structuresExtendedTags() {
        SyntaxTree tree = parser.parseTags("@Retry(maxAttempts = 3, on = [\"a\", 'b']) @Issues([{ \"1\" }]) # why");
        assertThat(tree.errors()).isEmpty();
        List<SyntaxNode> tags = only(tree.root().nodes(NodeKind.TAGS)).nodes(NodeKind.TAG);
        assertThat(tags).hasSize(2);
        SyntaxNode retry = tags.get(0).node(NodeKind.ARGUMENTS);
        assertThat(retry.nodes(NodeKind.ATTRIBUTE)).hasSize(2);
        assertThat(retry.nodes(NodeKind.ATTRIBUTE).get(1).node(NodeKind.LIST)).isNotNull();
        SyntaxNode list = tags.get(1).node(NodeKind.ARGUMENTS).node(NodeKind.LIST);
        assertThat(list.nodes(NodeKind.OBJECT)).hasSize(1);
    }

    @Test
    void structuresObjectLiteralsAndRejectsBracesAsArraysAndNestedTags() {
        SyntaxTree tree = parser.parseTags(
                "@Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = \"LIMITED\" }]) "
                        + "@Empty({}) @Positional({ \"v\" })");
        assertThat(tree.errors()).isEmpty();
        List<SyntaxNode> tags = only(tree.root().nodes(NodeKind.TAGS)).nodes(NodeKind.TAG);
        assertThat(tags).hasSize(3);
        SyntaxNode list = tags.get(0).node(NodeKind.ARGUMENTS).node(NodeKind.LIST);
        assertThat(list.nodes(NodeKind.OBJECT)).hasSize(2);
        SyntaxNode second = list.nodes(NodeKind.OBJECT).get(1);
        assertThat(second.nodes(NodeKind.ATTRIBUTE)).hasSize(2);
        assertThat(tags.get(1).node(NodeKind.ARGUMENTS).node(NodeKind.OBJECT).children())
                .extracting(SyntaxElement::text).containsExactly("{", "}");
        assertThat(tags.get(2).node(NodeKind.ARGUMENTS).node(NodeKind.OBJECT).tokens())
                .extracting(SyntaxToken::kind).contains(TokenKind.STRING);

        SyntaxTree braceArray = parser.parseTags("@Issues({ { \"1\" }, { \"2\" } })");
        assertThat(braceArray.errors()).extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);

        SyntaxTree nestedArrayTag = parser.parseTags("@Owners([@Owner(name = 'A')])");
        assertThat(nestedArrayTag.errors()).extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);

        SyntaxTree nestedAttrTag = parser.parseTags("@Audit(by = @User(id = \"U1\"))");
        assertThat(nestedAttrTag.errors()).extracting(Diagnostic::problem).containsExactly(Problem.UNEXPECTED_TOKEN);
    }

    @Test
    void reportsTagGrammarErrorsWhereTheyAre() {
        SyntaxTree tree = parser.parseTags("@Ok @Bad(x = )");
        assertThat(tree.errors()).extracting(Diagnostic::message, Diagnostic::offset)
                .containsExactly(Tuple.tuple("Expected a value but found ')'", 13));
        assertThat(tree.errors().get(0).arguments()).containsExactly(Map.entry("found", ")"));
        assertThat(tree.errors().get(0).list("expected")).containsExactly("VALUE");
    }

    @Test
    void readsTheDialectAndModeOfEachFeature() {
        SyntaxTree tree = parser.parse("""
                # language: es
                # extended: true
                Característica: Uno

                # language: pt
                Funcionalidade: Dois
                """);
        List<SyntaxNode> features = tree.root().nodes(NodeKind.FEATURE);
        assertThat(features).extracting(tree::dialect).containsExactly(TestDialects.SPANISH, TestDialects.PORTUGUESE);
        assertThat(features).extracting(tree::extended).containsExactly(true, true);
    }

    @Test
    void reportsUnknownDirectives() {
        SyntaxTree tree = parser.parse("# language: xx\n# extended: maybe\nFeature: F\n");
        assertThat(tree.errors()).extracting(Diagnostic::problem)
                .containsExactly(Problem.UNKNOWN_LANGUAGE, Problem.EXTENDED_FLAG_INVALID);
        assertThat(tree.errors().get(0).arguments()).containsEntry("language", "xx");
        assertThat(tree.errors().get(0).list("known")).containsExactly("en", "es", "pt");
        assertThat(tree.errors().get(1).message()).isEqualTo("'# extended:' takes true or false, not 'maybe'");
    }

    @Test
    void countsLinesAndColumnsWithoutTheByteOrderMark() {
        SyntaxTree tree = parser.parse("﻿Feature: x\r\n  Scenario: y\r\n");
        SyntaxNode feature = tree.root().nodes(NodeKind.FEATURE).get(0);
        assertThat(tree.column(feature.token(TokenKind.FEATURE_KEYWORD).offset())).isEqualTo(1);
        SyntaxToken scenario = feature.nodes(NodeKind.SCENARIO).get(0).token(TokenKind.SCENARIO_KEYWORD);
        assertThat(tree.line(scenario.offset())).isEqualTo(2);
        assertThat(tree.column(scenario.offset())).isEqualTo(3);
        assertThat(tree.lineText(1)).isEqualTo("Feature: x");
    }

    private static <T> T only(List<T> items) {
        assertThat(items).hasSize(1);
        return items.get(0);
    }
}
