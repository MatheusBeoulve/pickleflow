package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Comments stay where they were written, among tags, steps and table rows, and formatting settles at once. */
class GherkinFormatterCommentsTest {

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.standard();

    private static String format(String text) {
        return LANGUAGE.format(LANGUAGE.parse(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Feature: F\n@smoke @fast # why\nScenario: S\nGiven x\n",
        "Feature: F\n  @smoke\n  # explain\n  @fast\n  Scenario: S\n    Given x\n",
        "# extended: true\nFeature: F\n  @Retry(3)   # flaky\n  @smoke\n  Scenario: S\n    Given x\n",
        "# extended: true\nFeature: F\n  @smoke @fast # quick\n  @Retry(2)\n  Scenario: S\n    Given x\n",
        "Feature: F\n  Scenario: S\n    Given t\n      | a | b |\n      # note\n      | 1 | 22 |\n",
        "Feature: F\n  Scenario: S\n    Given x\n  # between\n    When y\n",
        "Feature: F\n  Scenario: S\n    Given t\n      | a | b |\n      | 1 |\n",
        "Feature: F\n  Scenario: S\n    Given t\n      \"\"\"\n      body\n",
    })
    void keepsEveryCommentAndSettlesAtOnce(String text) {
        String once = format(text);

        assertThat(format(once)).as("formatting the formatted text").isEqualTo(once);
        for (String comment : List.of("# why", "# explain", "# flaky", "# quick", "# note", "# between")) {
            if (text.contains(comment)) {
                assertThat(once).contains(comment);
            }
        }
    }

    @Test
    void aCommentStaysOnTheLineOfItsTags() {
        assertThat(format("# extended: true\nFeature: F\n  @Retry(3)   # flaky\n  @smoke\n  Scenario: S\n    Given x\n"))
                .isEqualTo("""
                        # extended: true
                        Feature: F

                          @Retry(3) # flaky
                          @smoke
                          Scenario: S
                            Given x
                        """);
        assertThat(format("# extended: true\nFeature: F\n  @smoke @fast # quick\n  @Retry(2)\n  Scenario: S\n    Given x\n"))
                .contains("  @smoke @fast # quick\n  @Retry(2)\n");
    }

    @Test
    void aCommentOnItsOwnLineIsIndentedWithWhatFollows() {
        assertThat(format("Feature: F\n  Scenario: S\n    Given x\n  # between\n    When y\n"))
                .endsWith("    Given x\n    # between\n    When y\n");
        assertThat(format("Feature: F\n  Scenario: S\n    Given t\n      | a | b |\n      # note\n      | 1 | 22 |\n"))
                .endsWith("      | a | b  |\n      # note\n      | 1 | 22 |\n");
    }

    @Test
    void keepsTheLineSeparatorOfTheText() {
        String crlf = "Feature: F\r\n  Scenario: S\r\n      Given x\r\n";
        SyntaxTree tree = LANGUAGE.parse(crlf);

        assertThat(LANGUAGE.format(tree)).isEqualTo("Feature: F\r\n\r\n  Scenario: S\r\n    Given x\r\n");
        assertThat(GherkinFormatter.format(tree)).isEqualTo(LANGUAGE.format(tree));
        assertThat(LANGUAGE.format(LANGUAGE.parse("Feature: F\n  Scenario: S\n"))).doesNotContain("\r");
        assertThat(LANGUAGE.format(tree, GherkinFormatter.Options.DEFAULT)).as("options given explicitly win")
                .isEqualTo("Feature: F\n\n  Scenario: S\n    Given x\n");
        assertThat(GherkinFormatter.Options.preservingLineSeparator("Feature: F\n"))
                .isEqualTo(GherkinFormatter.Options.DEFAULT);
    }

    @Test
    void optionsAreChecked() {
        assertThatThrownBy(() -> new GherkinFormatter.Options("\n", 100, "\n"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("line breaks");
        assertThatThrownBy(() -> new GherkinFormatter.Options("  ", -1, "\n"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tagWrapColumn");
        assertThatThrownBy(() -> new GherkinFormatter.Options("  ", 100, "\r"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Line separator");
    }

    @Test
    void anEmptyTableFormatsToNothing() {
        assertThat(GherkinFormatter.formatTable(List.of(), "  ", "\n")).isEmpty();
    }
}
