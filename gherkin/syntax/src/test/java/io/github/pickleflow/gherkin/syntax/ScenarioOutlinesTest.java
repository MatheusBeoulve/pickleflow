package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ScenarioOutlinesTest {

    private static final String FEATURE = """
            Feature: Cart
              Scenario Outline: Buy <item>
                Given I add <qty> of <item>
                Then subtotal matches <qty>

                Examples:
                  | item  | qty |
                  | apple | 2   |
            """;

    @Test
    void resolvesReferencesFromUsageOrHeaderAndComputesRenameEdits() {
        GherkinLanguage language = GherkinLanguage.standard();
        SyntaxTree tree = language.parse(FEATURE);

        int usageOffset = FEATURE.indexOf("<qty>");
        Optional<ScenarioOutlines.PlaceholderReferences> fromUsage = language.outlineReferencesAt(tree, usageOffset + 1);
        assertThat(fromUsage).isPresent();
        assertThat(fromUsage.get().name()).isEqualTo("qty");
        assertThat(fromUsage.get().declarations()).hasSize(1);
        assertThat(fromUsage.get().usages()).hasSize(2);

        int headerOffset = FEATURE.indexOf("qty |");
        Optional<ScenarioOutlines.PlaceholderReferences> fromHeader = ScenarioOutlines.referencesAt(tree, headerOffset);
        assertThat(fromHeader).contains(fromUsage.get());

        String renamed = TextEdit.apply(FEATURE, fromUsage.get().renameEdits("amount"));
        assertThat(renamed).isEqualTo("""
                Feature: Cart
                  Scenario Outline: Buy <item>
                    Given I add <amount> of <item>
                    Then subtotal matches <amount>

                    Examples:
                      | item  | amount |
                      | apple | 2   |
                """);
    }

    @Test
    void rejectsInvalidColumnRename() {
        SyntaxTree tree = GherkinLanguage.standard().parse(FEATURE);
        ScenarioOutlines.PlaceholderReferences refs =
                ScenarioOutlines.referencesAt(tree, FEATURE.indexOf("<item>") + 1).orElseThrow();
        assertThatIllegalArgumentException().isThrownBy(() -> refs.renameEdits("bad|name"));
        assertThatIllegalArgumentException().isThrownBy(() -> refs.renameEdits("<bad>"));
    }
}
