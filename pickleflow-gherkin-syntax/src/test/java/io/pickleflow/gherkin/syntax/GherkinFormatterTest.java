package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.api.docstring.DocStringLanguage;
import io.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.docstring.DocStringProblem;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GherkinFormatterTest {

    private static final GherkinSyntaxParser PARSER = new GherkinSyntaxParser(GherkinDialects.builtIn());

    @Test
    void textEditAppliesOutOfOrderAndRejectsOverlaps() {
        String base = "Feature: Checkout\n  Scenario: Pay\n    Given a cart\n";
        String updated = TextEdit.apply(base, List.of(
                TextEdit.replace(base.indexOf("cart"), base.indexOf("cart") + 4, "basket"),
                TextEdit.insert(0, "# extended: true\n"),
                TextEdit.replace(base.indexOf("Checkout"), base.indexOf("Checkout") + 8, "Orders")));
        assertThat(updated).isEqualTo("# extended: true\nFeature: Orders\n  Scenario: Pay\n    Given a basket\n");
        assertThat(TextEdit.apply(base, List.of())).isEqualTo(base);

        assertThatThrownBy(() -> TextEdit.apply("abcd", List.of(
                TextEdit.replace(1, 3, "x"),
                TextEdit.replace(2, 4, "y"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TextEdit.apply("abcd", List.of(
                TextEdit.insert(2, "x"),
                TextEdit.insert(2, "y"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TextEdit.apply("abcd", List.of(TextEdit.replace(2, 5, "x"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void formatsMessyValidGherkinIdempotently() {
        String messy = """
                # extended: true
                # top
                @smoke   @fast
                @Retry( maxAttempts=3 ) # retries
                Feature:   Messy
                  Line one

                    Line two
                  Rule: R
                    Scenario Outline: Row <n>
                      # note on step
                      Given value <n>
                        |x|longer|
                        |a\\|b|c|
                      Examples:
                      |n|
                      |1|
                """;
        String formatted = GherkinFormatter.format(PARSER.parse(messy));
        assertThat(formatted).isEqualTo("""
                # extended: true
                # top
                @smoke @fast
                @Retry(maxAttempts = 3) # retries
                Feature: Messy
                  Line one

                    Line two

                  Rule: R

                    Scenario Outline: Row <n>
                      # note on step
                      Given value <n>
                        | x    | longer |
                        | a\\|b | c      |

                      Examples:
                        | n |
                        | 1 |
                """);
        assertThat(GherkinFormatter.format(PARSER.parse(formatted))).isEqualTo(formatted);
    }

    @Test
    void supportsOptionsDocStringsTagsAndBom() {
        String raw = """
                \uFEFF# extended: true
                @Owner(team = "checkout-core", slack = "#alerts", tier = 1)
                Feature: Pay
                  Scenario: One
                    Given payload:
                      ```json
                      {"a":1}
                      ```
                """.replace("\n", "\r\n");

        DocStringLanguage json = new DocStringLanguage() {
            @Override
            public Set<String> contentTypes() {
                return Set.of("json");
            }

            @Override
            public List<DocStringProblem> validate(String content) {
                return List.of();
            }

            @Override
            public Optional<String> format(String content, int indent) {
                return Optional.of(" ".repeat(indent) + "{ \"a\": 1 }");
            }

            @Override
            public int priority() {
                return 0;
            }
        };
        GherkinLanguage language = GherkinLanguage.builder()
                .dialects(GherkinDialects.builtIn())
                .docStringLanguages(DocStringLanguages.of(List.of(json)))
                .build();
        GherkinFormatter.Options options = GherkinFormatter.Options.preservingLineSeparator(raw)
                .withIndent("    ")
                .withTagWrapColumn(40);

        String formatted = language.format(language.parse(raw), options);
        assertThat(formatted).isEqualTo("""
                \uFEFF# extended: true
                @Owner(
                    team = "checkout-core",
                    slack = "#alerts",
                    tier = 1
                )
                Feature: Pay

                    Scenario: One
                        Given payload:
                            ```json
                            { "a": 1 }
                            ```
                """.replace("\n", "\r\n"));
    }

    @Test
    void formatsBrokenFilesWithoutLosingText() {
        String broken = """
                # extended: true
                  Scenario: Early
                    Given loose

                @Owner(
                  team = "core"
                Feature: Broken
                  Scenario: Half
                    Given a table
                      | a | b |
                      | unclosed
                    And doc:
                      \"\"\"
                      unclosed doc
                      keeps lines
                """;
        SyntaxTree tree = PARSER.parse(broken);
        assertThat(tree.errors()).isNotEmpty();

        String formatted = GherkinFormatter.format(tree);
        assertThat(formatted).contains("""
                Scenario: Early
                  Given loose
                """);
        assertThat(formatted).contains("@Owner(\n  team = \"core\"\nFeature: Broken");
        assertThat(formatted).contains("| a | b |\n      | unclosed\n");
        assertThat(formatted).contains("      \"\"\"\n      unclosed doc\n      keeps lines\n");
        assertThat(formatted).doesNotEndWith("\"\"\"\n");
        assertThat(GherkinFormatter.format(PARSER.parse(""))).isEmpty();
        assertThat(GherkinFormatter.format(PARSER.parse("   \n  \n"))).isEmpty();
    }

    @Test
    void formatsObjectLiteralsAndArraysIdempotently() {
        String messy = """
                # extended: true
                @Owners([{ name='Roberto da Silva',access=FULL },{name=Julia , access="LIMITED"},{}])
                Feature: Access
                  Scenario: Check
                    Given ok
                """;
        String formatted = GherkinFormatter.format(PARSER.parse(messy));
        assertThat(formatted).contains(
                "@Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = \"LIMITED\" }, {}])");
        assertThat(GherkinFormatter.format(PARSER.parse(formatted))).isEqualTo(formatted);
    }
}
