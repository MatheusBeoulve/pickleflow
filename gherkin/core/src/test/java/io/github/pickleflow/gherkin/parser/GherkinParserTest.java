package io.github.pickleflow.gherkin.parser;

import io.github.pickleflow.gherkin.TestDialects;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.model.Comment;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class GherkinParserTest {

    /** The complete example of docs/extended-gherkin.md. */
    public static final String CHECKOUT = """
            # extended: true
            # language: en
            @Epic("Payments")
            @Owner(
              team = "checkout-core",
              slack = "#payments-alerts",
              tier = 1
            )
            Feature: Resilient Card Checkout
              As a shopper
              I want card payments to recover from transient gateway timeouts
              So that my order completes reliably

              Background:
                Given the payment gateway endpoint is "https://sandbox.payments.internal"
                And the gateway health check is active

              @Smoke
              @Jira("PAY-402")
              @Issues([{ "101" }, { "102" }])
              @Retry(maxAttempts = 3, delayMs = 250)
              @Timeout(30000)
              @Environments(["staging", "prod"])
              Scenario: Recover from a single gateway timeout
                Given a cart for customer "Ada Lovelace" with total 149.99
                And the following payment items:
                  | sku       | quantity | unitPrice |
                  | SUB-PRO-1 | 1        | 149.99    |
                When the customer submits payment with payload:
                  \"""json
                  {
                    "currency": "USD",
                    "amount": 149.99,
                    "idempotencyKey": "PAY-402-1"
                  }
                  \"""
                Then the payment status should be "AUTHORIZED"
                And the audit log should record attempt count 2
            """;

    public static final GherkinDialect PORTUGUESE = GherkinDialect.builder("pt", "Portuguese", "português")
            .featureKeywords("Funcionalidade").ruleKeywords("Regra").backgroundKeywords("Contexto")
            .scenarioKeywords("Cenário").scenarioOutlineKeywords("Esquema do Cenário").examplesKeywords("Exemplos")
            .givenKeywords("Dado").whenKeywords("Quando").thenKeywords("Então").andKeywords("E").butKeywords("Mas")
            .build();

    public static final GherkinDialects DIALECTS = GherkinDialects.of(PORTUGUESE);

    private final GherkinParser parser = new GherkinParser(DIALECTS);

    @Test
    void readsTheCompleteExample() {
        Feature feature = only(CHECKOUT);
        assertThat(feature.extended()).isTrue();
        assertThat(feature.language()).isEqualTo("en");
        assertThat(feature.line()).isEqualTo(9);
        assertThat(feature.description()).startsWith("  As a shopper\n  I want").endsWith("completes reliably");
        assertThat(feature.tags()).containsExactly(Tag.of("Epic", "Payments"),
                Tag.of("Owner", Map.of("team", "checkout-core", "slack", "#payments-alerts", "tier", 1)));
        assertThat(feature.background().steps()).extracting(StepNode::keyword)
                .containsExactly(StepKeyword.GIVEN, StepKeyword.AND);

        Scenario scenario = feature.scenarios().get(0);
        assertThat(scenario.line()).isEqualTo(24);
        assertThat(scenario.sourceUri()).isEqualTo(URI.create("inline:checkout"));
        assertThat(scenario.tags()).containsExactly(Tag.of("Smoke"), Tag.of("Jira", "PAY-402"),
                Tag.of("Issues", List.of(Map.of("value", "101"), Map.of("value", "102"))),
                Tag.of("Retry", Map.of("maxAttempts", 3, "delayMs", 250)), Tag.of("Timeout", 30000),
                Tag.of("Environments", List.of("staging", "prod")));
        assertThat(scenario.steps().get(1).dataTable().rows())
                .containsExactly(List.of("sku", "quantity", "unitPrice"), List.of("SUB-PRO-1", "1", "149.99"));
        assertThat(scenario.steps().get(2).docString().contentType()).isEqualTo("json");
        assertThat(scenario.steps().get(2).docString().content()).startsWith("{\n  \"currency\"").endsWith("\n}");
        assertThat(feature.comments()).containsExactly(new Comment(" extended: true", 1), new Comment(" language: en", 2));
    }

    @Test
    void readsStandardTagsAsWholeWords() {
        Feature feature = only("@smoke @Retry(3) # note\nFeature: F\n  Scenario: S\n    Given a\n");
        assertThat(feature.extended()).isFalse();
        assertThat(feature.tags()).containsExactly(Tag.of("smoke"), Tag.of("Retry(3)"));
        assertThat(feature.comments()).containsExactly(new Comment(" note", 1));
    }

    @Test
    void readsOutlinesRulesAndArguments() {
        Feature feature = only("""
                # extended: true
                Feature: Pricing
                  Background:
                    Given a catalogue
                  Rule: Discounts
                    Background:
                      Given a member
                    @Smoke
                    Scenario Outline: Discount for <kind>
                      Then the total is <total>
                        | a \\| b | c\\\\d | e\\nf |
                      @Big(1.50)
                      Examples: Members
                        | kind   | total |
                        | member | 90    |
                      Examples:
                        | kind  | total |
                        | guest | 100   |
                """);
        Rule rule = feature.rules().get(0);
        assertThat(rule.background().steps()).hasSize(1);
        Scenario outline = rule.scenarios().get(0);
        assertThat(outline.isOutline()).isTrue();
        assertThat(outline.steps().get(0).dataTable().rows().get(0)).containsExactly("a | b", "c\\d", "e\nf");
        Examples members = outline.examples().get(0);
        assertThat(members.name()).isEqualTo("Members");
        assertThat(members.tags()).containsExactly(Tag.of("Big", new BigDecimal("1.50")));
        assertThat(members.headers()).containsExactly("kind", "total");
        assertThat(outline.examples().get(1).rows()).containsExactly(List.of("guest", "100"));
    }

    @Test
    void readsSeveralFeaturesInTheirOwnLanguages() {
        List<Feature> features = parser.read("""
                # first
                Feature: Registration
                  Scenario: New visitor
                    Given a visitor

                # language: pt
                # extended: true
                @Contexto("senha")
                Funcionalidade: Senha
                  Cenário: Redefinir
                    Dado um usuário
                    Quando pede a redefinição
                """, URI.create("inline:two"));
        assertThat(features).extracting(Feature::language).containsExactly("en", "pt");
        assertThat(features.get(0).comments()).extracting(Comment::text).containsExactly(" first");
        assertThat(features.get(1).comments()).extracting(Comment::text).containsExactly(" language: pt", " extended: true");
        assertThat(features.get(1).tags()).containsExactly(Tag.of("Contexto", "senha"));
        assertThat(features.get(1).scenarios().get(0).steps()).extracting(StepNode::rawKeyword).containsExactly("Dado", "Quando");
    }

    @Test
    void keepsDocStringsAsWrittenWithoutTheirMargin() {
        Feature feature = only("""
                Feature: F
                  Scenario: S
                    Given text
                      ```xml
                        <a/>
                      \\`\\`\\`
                      ```
                """);
        assertThat(feature.scenarios().get(0).steps().get(0).docString().content()).isEqualTo("  <a/>\n```");
    }

    @Test
    void readsNothingFromCommentsAndBlankLines() {
        assertThat(parser.read("", null)).isEmpty();
        assertThat(parser.read("# nothing\n\n", null)).isEmpty();
    }

    @Test
    void reportsTheLineThatIsWrong() {
        fails("Scenario: S\n", 1);
        fails("Feature: F\n  Given a step outside a scenario\n", 2);
        fails("Feature: F\n  Scenario: S\n    Given a\n    loose words\n", 4);
        fails("Feature: F\n  Scenario: S\n    Given a\n      | a | b |\n      | c |\n", 5);
        fails("Feature: F\n  Scenario: S\n    Given a\n      | a\n", 4);
        fails("Feature: F\n  Scenario: S\n    Given a\n      \"\"\"\n      open\n", 4);
        fails("Feature: F\n  @t\n  Background:\n", 3);
        fails("Feature: F\n  Scenario: S\n  Background:\n", 3);
        fails("Feature: F\n  Scenario Outline: S\n    Examples:\n      | a |\n    Given late\n", 5);
        fails("# extended: true\n@Retry(maxAttempts 3)\nFeature: F\n", 2);
        fails("# extended: true\n@Owner(\n  team = \"x\"\nFeature: F\n", 2);
        fails("# language: xx\nFeature: F\n", 1);
        fails("Feature: F\n  @dangling\n", 2);
    }

    @Test
    void reportsEveryProblemWithItsCode() {
        String text = "Feature: F\n  Scenario: S\n    Given a\n      | a | b |\n      | c |\n    loose words\n";
        assertThatThrownBy(() -> parser.read(text, null)).isInstanceOfSatisfying(GherkinSyntaxException.class, e -> {
            assertThat(e.issues()).extracting(GherkinSyntaxException.Issue::code, GherkinSyntaxException.Issue::line)
                    .containsExactly(Tuple.tuple("ROW_WIDTH", 5),
                            Tuple.tuple("UNEXPECTED_TEXT", 6));
            assertThat(e.line()).isEqualTo(5);
            assertThat(e.getMessage()).isEqualTo("line 5: This row has 1 cell, the table has 2 (and 1 more)");
        });
    }

    @Test
    void assemblesATreeAlreadyParsedAsItReadsTheText() {
        SyntaxTree tree = new GherkinSyntaxParser(DIALECTS).parse(CHECKOUT);

        assertThat(GherkinParser.features(tree, URI.create("inline:checkout")))
                .isEqualTo(parser.read(CHECKOUT, URI.create("inline:checkout")));
    }

    @Test
    void refusesATreeWithSyntaxErrorsWithEveryOne() {
        SyntaxTree tree = new GherkinSyntaxParser(DIALECTS)
                .parse("Feature: F\n  Scenario: S\n    Given a\n      | a | b |\n      | c |\n    loose words\n");

        assertThatThrownBy(() -> GherkinParser.features(tree, null))
                .isInstanceOfSatisfying(GherkinSyntaxException.class, e -> assertThat(e.issues())
                        .extracting(GherkinSyntaxException.Issue::code)
                        .containsExactly("ROW_WIDTH", "UNEXPECTED_TEXT"));
    }

    private void fails(String text, int line) {
        assertThatThrownBy(() -> parser.read(text, null))
                .isInstanceOfSatisfying(GherkinSyntaxException.class, e -> assertThat(e.line()).as(text).isEqualTo(line));
    }

    private Feature only(String text) {
        List<Feature> features = parser.read(text, URI.create("inline:checkout"));
        assertThat(features).hasSize(1);
        return features.get(0);
    }

    @Test
    void writesErrorsTheSameInEveryLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThatThrownBy(() -> new GherkinParser().read("Scenario Outline: first\n"))
                    .isInstanceOf(GherkinSyntaxException.class).hasMessageContaining("an outline header here");
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void readsAStreamOfUnknownSource() throws Exception {
        InputStream input = new ByteArrayInputStream(
                "Feature: Streamed\n  Scenario: S\n    Given a step\n".getBytes(StandardCharsets.UTF_8));

        List<Feature> features = new GherkinParser().read(input, null);

        assertThat(features).singleElement().satisfies(feature -> {
            assertThat(feature.name()).isEqualTo("Streamed");
            assertThat(feature.sourceUri()).isNull();
        });
    }

    @Test
    void readsOnlyEnglishUnlessOtherDialectsAreOptedIn() {
        String portuguese = """
                # language: pt
                Funcionalidade: Pagamento
                  Cenário: Aprovado
                    Dado um cartão válido
                """;

        assertThatThrownBy(() -> new GherkinParser().read(portuguese))
                .isInstanceOfSatisfying(GherkinSyntaxException.class, e -> assertThat(e.line()).isEqualTo(1));
        assertThat(new GherkinParser(TestDialects.all()).read(portuguese))
                .singleElement().extracting(Feature::language, Feature::name)
                .containsExactly("pt", "Pagamento");
    }
}
