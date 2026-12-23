package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class CompletionContextTest {

    private static List<String> labels(GherkinLanguage language, String withCursor) {
        int cursor = withCursor.indexOf('^');
        String text = withCursor.replace("^", "");
        return language.complete(language.parse(text), cursor).stream().map(Completions.Item::label).toList();
    }

    @Nested
    class Keywords {

        private final GherkinLanguage language = GherkinLanguage.builder().build();

        private List<String> at(String withCursor) {
            return labels(language, withCursor);
        }

        @Test
        void onlyFeatureBeforeAFeature() {
            assertThat(at("^")).containsExactly("Feature:", "Business Need:", "Ability:");
            assertThat(at("# extended: true\n^")).containsOnly("Feature:", "Business Need:", "Ability:");
        }

        @Test
        void sectionsUnderAFeatureAndNoSteps() {
            assertThat(at("Feature: F\n  ^\n")).containsExactly(
                    "Scenario:", "Example:", "Scenario Outline:", "Scenario Template:", "Background:", "Rule:");
            assertThat(at("Feature: F\n  Rule: R\n    ^\n"))
                    .contains("Scenario:", "Background:", "Rule:")
                    .doesNotContain("Given", "Examples:", "Feature:");
        }

        @Test
        void backgroundOnlyBeforeScenariosAndOnce() {
            assertThat(at("Feature: F\n  Scenario: S\n    Given a\n\n  ^\n")).doesNotContain("Background:");
            assertThat(at("Feature: F\n  Background:\n    Given a\n  ^\n")).doesNotContain("Background:");
            assertThat(at("Feature: F\n  Rule: R\n    ^\n")).contains("Background:");
        }

        @Test
        void anotherFeatureOnlyInExtendedFiles() {
            assertThat(at("Feature: F\n  Scenario: S\n    Given a\n^\n")).doesNotContain("Feature:");
            assertThat(at("# extended: true\nFeature: F\n  Scenario: S\n    Given a\n^\n")).contains("Feature:");
        }

        @Test
        void stepsFirstInAScenarioAndContinuationsOnlyAfterAStep() {
            assertThat(at("Feature: F\n  Scenario: S\n    ^\n"))
                    .startsWith("Given", "When", "Then")
                    .doesNotContain("And", "But", "Examples:", "Feature:");
            assertThat(at("Feature: F\n  Scenario: S\n    Given a\n    ^\n"))
                    .startsWith("When", "And", "Then", "But", "Given");
            assertThat(at("Feature: F\n  Scenario: S\n    When a\n    ^\n")).startsWith("Then", "And");
        }

        @Test
        void aBackgroundSetsContextSoItsContinuationsComeFirst() {
            assertThat(at("Feature: F\n  Background:\n    ^\n")).startsWith("Given", "When", "Then");
            assertThat(at("Feature: F\n  Background:\n    Given a\n    ^\n"))
                    .startsWith("And", "Given", "But", "When", "Then");
        }

        @Test
        void theFilesOwnScenariosRankTheKeywordsAfterAStep() {
            String chainsAnd = """
                    Feature: F
                      Scenario: A
                        Given a
                        And b
                        And c
                        When d
                        Then e
                      Scenario: B
                        Given a
                        And b
                        And c
                        When d
                        Then e
                      Scenario: C
                        Given a
                        ^
                    """;
            assertThat(at(chainsAnd)).as("this file chains And after Given")
                    .startsWith("And", "When", "Then", "But", "Given");

            String little = """
                    Feature: F
                      Scenario: A
                        Given a
                        And b
                      Scenario: C
                        Given a
                        ^
                    """;
            assertThat(at(little)).as("too little evidence: the usual order")
                    .startsWith("When", "And", "Then", "But", "Given");
        }

        @Test
        void scenariosUnderABackgroundLearnTheirFirstStepApart() {
            String source = """
                    Feature: F
                      Background:
                        Given a shop
                      Scenario: A
                        When I buy
                        Then I own
                      Scenario: B
                        When I buy
                        Then I own
                      Scenario: C
                        When I sell
                        Then I lose
                      Scenario: D
                        ^
                    """;
            assertThat(at(source)).startsWith("When", "Given", "Then");
            assertThat(at("Feature: F\n  Background:\n    Given a shop\n  Scenario: D\n    ^\n"))
                    .as("no scenario to learn from yet").startsWith("Given", "When", "Then");
        }

        @Test
        void theColumnDecidesWhetherAScenarioGoesOn() {
            String outcome = "Feature: F\n  Scenario: S\n    Given a\n    When b\n    Then c\n";
            assertThat(at(outcome + "    ^\n")).startsWith("And", "But", "Then");
            assertThat(at(outcome + "\n    ^\n")).as("a blank line alone does not end it").startsWith("And");
            assertThat(at(outcome + "\n  ^\n")).startsWith("Scenario:", "Example:", "Scenario Outline:")
                    .contains("And");
        }

        @Test
        void examplesOnlyInOutlines() {
            assertThat(at("Feature: F\n  Scenario: S\n    Given a\n    Ex^\n")).containsExactly("Example:");
            assertThat(at("Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Ex^\n"))
                    .containsExactly("Examples:", "Example:");
        }

        @Test
        void noStepsAfterAnOutlinesExamples() {
            assertThat(at("""
                    Feature: F
                      Scenario Outline: S
                        Given a <x>
                        Examples:
                          | x |
                          | 1 |
                        ^
                    """))
                    .startsWith("Examples:", "Scenarios:", "Scenario:")
                    .doesNotContain("Given", "When", "Then", "And", "But");
        }

        @Test
        void aDedentedLinePutsTheNextSectionsFirst() {
            assertThat(at("Feature: F\n  Scenario: S\n    Given a\n  ^\n")).startsWith("Scenario:").contains("And");
        }

        @Test
        void typedPrefixIgnoresCase() {
            assertThat(at("Feature: F\n  Scenario: S\n    Given a\n    an^\n")).containsExactly("And");
        }
    }

    @Nested
    class Steps {

        private final GherkinLanguage language = GherkinLanguage.builder()
                .stepTypes(List.of(
                        StepType.of("items", StepType.Kind.GIVEN, "I have {int} items in {string}",
                                List.of(StepType.Parameter.of("count", "int"), StepType.Parameter.of("cart", "String")),
                                StepType.Argument.NONE, ""),
                        StepType.of("paint", StepType.Kind.WHEN, "I paint it {color}", List.of(),
                                StepType.Argument.DOC_STRING, ""),
                        StepType.regex("see", StepType.Kind.THEN, "^I see (\\d+) items?$"),
                        StepType.of("users", StepType.Kind.GIVEN, "the users", List.of(),
                                StepType.Argument.DATA_TABLE, "")))
                .replaceParameterTypes(withColor())
                .build();

        private static List<ParameterTypeSchema> withColor() {
            List<ParameterTypeSchema> types = new ArrayList<>(ParameterTypeSchema.defaults());
            types.add(new ParameterTypeSchema("{color}", List.of("red|green|blue"), 0, "", "Color", ""));
            return types;
        }

        private Completions.Item first(String withCursor) {
            int cursor = withCursor.indexOf('^');
            String text = withCursor.replace("^", "");
            return language.complete(language.parse(text), cursor).get(0);
        }

        private static List<Object> stops(Completions.Item item) {
            return item.tabStops().stream()
                    .map(stop -> (Object) tuple(item.insertText().substring(stop.offset(), stop.end()), stop.name(),
                            stop.choices()))
                    .toList();
        }

        @Test
        void fillsEachParameterWithAValueItsTypeMatches() {
            Completions.Item item = first("Feature: F\n  Scenario: S\n    Given I h^\n");
            assertThat(item.insertText()).isEqualTo("I have 1 items in \"cart\"");
            assertThat(stops(item)).containsExactly(
                    tuple("1", "count", List.of()), tuple("cart", "cart", List.of()));
        }

        @Test
        void keepsTheValuesAlreadyTyped() {
            assertThat(first("Feature: F\n  Scenario: S\n    Given I have 12 it^\n").insertText())
                    .isEqualTo("I have 12 items in \"cart\"");
            assertThat(first("Feature: F\n  Scenario: S\n    Given I have 5 items in \"x^\n").insertText())
                    .isEqualTo("I have 5 items in \"cart\"");
        }

        @Test
        void offersEnumerationsAndOpensTheDocStringTheStepExpects() {
            Completions.Item item = first("Feature: F\n  Scenario: S\n    When ^\n");
            assertThat(item.insertText()).isEqualTo("I paint it red\n      \"\"\"\n      \n      \"\"\"");
            assertThat(stops(item)).containsExactly(
                    tuple("red", "color", List.of("red", "green", "blue")), tuple("", "content", List.of()));
        }

        @Test
        void opensTheDataTableTheStepExpectsUnlessOneFollows() {
            assertThat(first("Feature: F\n  Scenario: S\n    Given the^\n").insertText())
                    .isEqualTo("the users\n      | column |");
            assertThat(first("Feature: F\n  Scenario: S\n    Given the^\n      | name |\n").insertText())
                    .isEqualTo("the users");
        }

        @Test
        void readsRegularExpressionsAsText() {
            Completions.Item item = first("Feature: F\n  Scenario: S\n    Then ^\n");
            assertThat(item.insertText()).isEqualTo("I see 1 items");
            assertThat(stops(item)).containsExactly(tuple("1", "arg0", List.of()));
        }

        @Test
        void writesTheTableHeaderTheGlueExpects() {
            GherkinLanguage tables = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("customers", StepType.Kind.GIVEN, "these customers", List.of(),
                            StepType.Argument.DATA_TABLE, "")
                            .withTable(new StepType.TableHeader(List.of("name", "email"), false)),
                    StepType.of("customer", StepType.Kind.GIVEN, "this customer", List.of(),
                            StepType.Argument.DATA_TABLE, "")
                            .withTable(new StepType.TableHeader(List.of("name", "email"), true)))).build();
            String rows = "Feature: F\n  Scenario: S\n    Given these^\n";
            Completions.Item customers = tables.complete(tables.parse(rows.replace("^", "")), rows.indexOf('^')).get(0);
            assertThat(customers.insertText()).isEqualTo("these customers\n      | name | email |\n      | name | email |");
            assertThat(stops(customers)).containsExactly(
                    tuple("name", "name", List.of()), tuple("email", "email", List.of()));
            assertThat(customers.tabStops().get(0).offset()).isGreaterThan(customers.insertText().lastIndexOf('\n'));

            String column = "Feature: F\n  Scenario: S\n    Given this^\n";
            Completions.Item customer = tables.complete(tables.parse(column.replace("^", "")), column.indexOf('^'))
                    .get(0);
            assertThat(customer.insertText()).isEqualTo("this customer\n      | name  | value |\n      | email | value |");
            assertThat(stops(customer)).containsExactly(
                    tuple("value", "name", List.of()), tuple("value", "email", List.of()));
        }

        @Test
        void writesRegularExpressionsAsTextTheyMatch() {
            assertThat(regexText("^I wait (\\d+) [sS]econds?\\.$")).isEqualTo("I wait 1 seconds.");
            assertThat(regexText("^the (?:user|admin) \"([^\"]*)\" logs in(?: again)?$"))
                    .isEqualTo("the user \"arg0\" logs in");
            assertThat(regexText("^code \\w{3}-\\d{2,4} is (?<state>open|closed)\\b$")).isEqualTo("code aaa-11 is open");
            assertThat(regexText("^I see .+ on (?i)the page$")).isEqualTo("I see . on the page");
            // what it cannot write it leaves as written
            assertThat(regexText("^I see (\\d+) \\p{Lu}$")).isEqualTo("I see (\\d+) \\p{Lu}");
        }

        private static String regexText(String regex) {
            GherkinLanguage regexLanguage = GherkinLanguage.builder()
                    .stepTypes(List.of(StepType.regex("r", StepType.Kind.ANY, regex))).build();
            String text = "Feature: F\n  Scenario: S\n    Given ^\n";
            return regexLanguage.complete(regexLanguage.parse(text.replace("^", "")), text.indexOf('^')).get(0)
                    .insertText();
        }

        @Test
        void usesTheOutlinesColumnsInAnOutline() {
            Completions.Item item = first("""
                    Feature: F
                      Scenario Outline: S
                        Given I^
                        Examples:
                          | count | total |
                          | 1     | 2     |
                    """);
            assertThat(item.insertText()).isEqualTo("I have <count> items in \"cart\"");
            assertThat(stops(item)).containsExactly(
                    tuple("<count>", "count", List.of("<count>", "<total>")),
                    tuple("cart", "cart", List.of("cart", "<count>", "<total>")));
        }
    }
}
