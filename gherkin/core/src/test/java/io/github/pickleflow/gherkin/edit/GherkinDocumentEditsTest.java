package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.TestDialects;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Edits of headers, tags, steps, tables and blocks: each changes only what it must, keeping the rest of the text. */
class GherkinDocumentEditsTest {

    private static String edit(String text, UnaryOperator<FeatureEdit> edit) {
        return GherkinDocument.parse(text).editFeature(0, edit).text();
    }

    private static String editScenario(String text, UnaryOperator<ScenarioEdit> edit) {
        return edit(text, feature -> feature.editScenario(0, edit));
    }

    private static String editStep(String text, UnaryOperator<StepEdit> edit) {
        return editScenario(text, scenario -> scenario.editStep(0, edit));
    }

    @Nested
    class Names {

        @Test
        void anEmptyNameLeavesTheKeywordAndColon() {
            assertThat(edit("Feature: Shop\n\n  Scenario: Buy\n    Given a cart\n", feature -> feature.rename("")))
                    .isEqualTo("Feature:\n\n  Scenario: Buy\n    Given a cart\n");
            assertThat(edit("Feature: F\n  Background: Setup\n    Given x\n",
                    feature -> feature.editBackground(background -> background.rename(""))))
                    .isEqualTo("Feature: F\n  Background:\n    Given x\n");
        }

        @Test
        void aNamelessHeaderGetsItsName() {
            assertThat(edit("Feature:\n\n  Scenario: Buy\n    Given a cart\n", feature -> feature.rename("Shop")))
                    .isEqualTo("Feature: Shop\n\n  Scenario: Buy\n    Given a cart\n");
            assertThat(edit("Feature: F\n  Background:\n    Given x\n",
                    feature -> feature.editBackground(background -> background.rename("Setup"))))
                    .isEqualTo("Feature: F\n  Background: Setup\n    Given x\n");
        }

        @Test
        void aNameWrittenAgainstTheColonGetsASpace() {
            assertThat(edit("Feature:Shop\n  Scenario: Buy\n    Given x\n", feature -> feature.rename("Store")))
                    .isEqualTo("Feature: Store\n  Scenario: Buy\n    Given x\n");
        }
    }

    @Nested
    class Tags {

        @Test
        void aFlagJoinsTheTagLineThere() {
            assertThat(editScenario("Feature: F\n  @smoke\n  Scenario: S\n    Given x\n",
                    scenario -> scenario.addTag("@fast")))
                    .isEqualTo("Feature: F\n  @smoke @fast\n  Scenario: S\n    Given x\n");
        }

        @Test
        void anAnnotationTagMakesTheFeatureExtended() {
            assertThat(editScenario("Feature: F\n  Scenario: S\n    Given x\n",
                    scenario -> scenario.addTag(Tag.of("Retry", 3))))
                    .isEqualTo("# extended: true\nFeature: F\n  @Retry(3)\n  Scenario: S\n    Given x\n");
        }

        @Test
        void aTagGoesAfterAByteOrderMark() {
            assertThat(edit("﻿Feature: F\n  Scenario: S\n    Given x\n", feature -> feature.addTag("@smoke")))
                    .isEqualTo("﻿@smoke\nFeature: F\n  Scenario: S\n    Given x\n");
        }

        @Test
        void puttingATagReplacesEveryOneOfItsName() {
            assertThat(editScenario("""
                    # extended: true
                    Feature: F
                      @Retry(1) @smoke @Retry(2)
                      Scenario: S
                        Given x
                    """, scenario -> scenario.putTag(Tag.of("Retry", 5))))
                    .isEqualTo("# extended: true\nFeature: F\n  @smoke\n  @Retry(5)\n  Scenario: S\n    Given x\n");
            assertThat(editScenario("""
                    # extended: true
                    Feature: F
                      @Retry(1)
                      @smoke
                      @Retry(2)
                      Scenario: S
                        Given x
                    """, scenario -> scenario.putTag(Tag.of("Retry", 5))))
                    .isEqualTo("# extended: true\nFeature: F\n  @Retry(5)\n  @smoke\n  Scenario: S\n    Given x\n");
        }

        @Test
        void aTagWrittenOnSeveralLinesGoesWhole() {
            assertThat(editScenario("""
                    # extended: true
                    Feature: F
                      @Owners([
                        'a',
                        'b'
                      ])
                      @smoke
                      Scenario: S
                        Given x
                    """, scenario -> scenario.removeTag("Owners")))
                    .isEqualTo("# extended: true\nFeature: F\n  @smoke\n  Scenario: S\n    Given x\n");
        }

        @Test
        void removingATagSharingItsLineKeepsTheOthers() {
            String tags = "@a @b @c\nFeature: F\n";

            assertThat(edit(tags, feature -> feature.removeTag("a"))).isEqualTo("@b @c\nFeature: F\n");
            assertThat(edit(tags, feature -> feature.removeTag("b"))).isEqualTo("@a @c\nFeature: F\n");
            assertThat(edit(tags, feature -> feature.removeTag("c"))).isEqualTo("@a @b\nFeature: F\n");
            assertThat(edit("@a\n@b @c\nFeature: F\n", feature -> feature.removeTag("b").removeTag("c")))
                    .as("a line left without tags goes").isEqualTo("@a\nFeature: F\n");
        }

        @Test
        void removingAnAbsentTagChangesNothing() {
            GherkinDocument document = GherkinDocument.parse("Feature: F\n  @smoke\n  Scenario: S\n    Given x\n");
            assertThat(document.editFeature(0, feature -> feature.editScenario(0, scenario -> scenario
                    .removeTag("nope")))).isSameAs(document);
        }
    }

    @Nested
    class Steps {

        private static final String TABLE = """
                Feature: F
                  Scenario: S
                    Given a cart
                      | item | qty |
                      | book | 1   |
                """;

        @Test
        void textCanBeRemovedAndAdded() {
            assertThat(editStep(TABLE, step -> step.setText("")))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given\n      | item | qty |\n      | book | 1   |\n");
            assertThat(editStep("Feature: F\n  Scenario: S\n    Given\n", step -> step.setText("a cart")))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given a cart\n");
        }

        @Test
        void aKeywordIsReplacedInPlace() {
            assertThat(editStep("Feature: F\n  Scenario: S\n    * a cart\n", step -> step.setKeyword(StepKeyword.WHEN)))
                    .isEqualTo("Feature: F\n  Scenario: S\n    When a cart\n");
            assertThatThrownBy(() -> editStep(TABLE, step -> step.setKeyword("Given\nWhen")))
                    .isInstanceOf(GherkinException.class).hasMessageContaining("Invalid step keyword");
        }

        @Test
        void addedStepsGoAfterTheLastStepOrTheDescription() {
            assertThat(editScenario("Feature: F\n  Scenario: S\n    A description\n",
                    scenario -> scenario.addStep(StepNode.when("it runs"))))
                    .isEqualTo("Feature: F\n  Scenario: S\n    A description\n    When it runs\n");
            assertThat(editScenario("Feature: F\n  Scenario: S\n    Given x",
                    scenario -> scenario.addStep(StepNode.then("done"))))
                    .as("text without a final line break keeps none")
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given x\n    Then done");
        }

        @Test
        void anAddedDocStringKeepsItsBlankLines() {
            StepNode posting = StepNode.builder().keyword(StepKeyword.WHEN).text("posting")
                    .docString(new DocString("json", "{\"a\":1}\n\n{\"b\":2}", "\"\"\"")).build();
            assertThat(editScenario("Feature: F\n  Scenario: S\n    Given x\n", scenario -> scenario.addStep(posting)))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given x\n    When posting\n      \"\"\"json\n"
                            + "      {\"a\":1}\n\n      {\"b\":2}\n      \"\"\"\n");
        }

        @Test
        void aStepCannotHoldALineBreak() {
            assertThatThrownBy(() -> editScenario(TABLE, scenario -> scenario.addStep(StepNode.when("a\nb"))))
                    .isInstanceOf(GherkinException.class).hasMessageContaining("line break");
        }

        @Test
        void removingTheLastStepKeepsTheBlankLineBeforeTheNextBlock() {
            String text = "Feature: F\n  Scenario: S\n    Given a\n\n  Scenario: T\n    Given b\n";
            assertThat(editScenario(text, scenario -> scenario.removeStep(0)))
                    .isEqualTo("Feature: F\n  Scenario: S\n\n  Scenario: T\n    Given b\n");
            assertThat(editScenario(text, scenario -> scenario.removeStep(0).addStep(StepNode.given("c"))))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given c\n\n  Scenario: T\n    Given b\n");
            assertThat(edit("Feature: F\n  Background:\n    Given setup\n\n  @smoke\n  Scenario: A\n    Given a\n",
                    feature -> feature.editBackground(background -> background.removeStep(0))))
                    .isEqualTo("Feature: F\n  Background:\n\n  @smoke\n  Scenario: A\n    Given a\n");
        }

        @Test
        void removingAStepWithSiblingsAfterItTakesOneBlankLine() {
            assertThat(editScenario("Feature: F\n  Scenario: S\n    Given a\n\n    When b\n", scenario -> scenario
                    .removeStep(0))).isEqualTo("Feature: F\n  Scenario: S\n    When b\n");
        }
    }

    @Nested
    class Tables {

        private static final String TABLE = """
                Feature: F
                  Scenario: S
                    Given a cart
                      | item | qty |
                      | book | 1   |
                """;

        @Test
        void removingTheLastRowRemovesTheTable() {
            assertThat(editStep("Feature: F\n  Scenario: S\n    Given a cart\n      | item |\n    When paying\n",
                    step -> step.removeRow(0)))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given a cart\n    When paying\n");
        }

        @Test
        void anAddedRowKeepsTheMissingFinalLineBreakMissing() {
            assertThat(editStep("Feature: F\n  Scenario: S\n    Given a cart\n      | item |\n      | book |",
                    step -> step.addRow(List.of("pen"))))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given a cart\n      | item |\n      | book |\n"
                            + "      | pen  |");
        }

        @Test
        void cellsAndRowsMustExistAndFit() {
            assertThatThrownBy(() -> editStep(TABLE, step -> step.setCell(5, 0, "x")))
                    .isInstanceOf(GherkinException.class).hasMessage("No table row at index 5");
            assertThatThrownBy(() -> editStep(TABLE, step -> step.setCell(0, 9, "x")))
                    .isInstanceOf(GherkinException.class).hasMessage("No table column at index 9");
            assertThatThrownBy(() -> editStep(TABLE, step -> step.addRow(List.of("a"))))
                    .isInstanceOf(GherkinException.class).hasMessage("Expected 2 cells but got 1");
        }
    }

    @Nested
    class Blocks {

        private static final String RULES = """
                Feature: F
                  Rule: R
                    Background:
                      Given setup

                    @smoke
                    Scenario: A
                      Given a

                    Scenario: B
                      Given b

                  Rule: Other
                    Scenario: C
                      Given c
                """;

        @Test
        void rulesAreEditedByName() {
            assertThat(edit(RULES, feature -> feature.editRule("R", rule -> rule.rename("Renamed").addTag("@tagged")
                    .removeScenario("B").editScenario(0, scenario -> scenario.removeTag("smoke"))
                    .editBackground(background -> background.removeStep(0).addStep(StepNode.given("fresh"))))))
                    .isEqualTo("""
                            Feature: F
                              @tagged
                              Rule: Renamed
                                Background:
                                  Given fresh

                                Scenario: A
                                  Given a

                              Rule: Other
                                Scenario: C
                                  Given c
                            """);
        }

        @Test
        void aRuleIsRemovedWithItsBlankLine() {
            assertThat(edit(RULES, feature -> feature.removeRule(1)))
                    .isEqualTo("""
                            Feature: F
                              Rule: R
                                Background:
                                  Given setup

                                @smoke
                                Scenario: A
                                  Given a

                                Scenario: B
                                  Given b
                            """);
        }

        @Test
        void missingBlocksAreReported() {
            assertThatThrownBy(() -> edit(RULES, feature -> feature.editRule("Other", rule -> rule
                    .editBackground(background -> background)))).isInstanceOf(GherkinException.class)
                    .hasMessage("Rule has no background");
            assertThatThrownBy(() -> edit(RULES, feature -> feature.editRule("Nope", rule -> rule)))
                    .isInstanceOf(GherkinException.class).hasMessage("No rule named 'Nope'");
        }

        @Test
        void anAnnotatedRuleOrScenarioMakesTheFeatureExtended() {
            Rule rule = Rule.builder().name("R").addTag(Tag.of("Retry", 2))
                    .addScenario(Scenario.builder().name("In rule").addStep(StepNode.given("y")).build()).build();
            assertThat(edit("Feature: F\n  Scenario: S\n    Given x\n", feature -> feature.addRule(rule)))
                    .isEqualTo("""
                            # extended: true
                            Feature: F
                              Scenario: S
                                Given x

                              @Retry(2)
                              Rule: R

                                Scenario: In rule
                                  Given y
                            """);

            Scenario added = Scenario.builder().name("New").addTag(Tag.of("Retry", 2)).addStep(StepNode.given("z")).build();
            assertThat(edit("Feature: F\n  Scenario: S\n    Given x\n\n  Rule: R\n    Scenario: T\n      Given y\n",
                    feature -> feature.addScenario(added)))
                    .as("before the rules").isEqualTo("""
                            # extended: true
                            Feature: F
                              Scenario: S
                                Given x

                              @Retry(2)
                              Scenario: New
                                Given z

                              Rule: R
                                Scenario: T
                                  Given y
                            """);
        }

        @Test
        void featuresAreAddedAndRemoved() {
            Feature shop = Feature.builder().name("New")
                    .addScenario(Scenario.builder().name("S").addStep(StepNode.given("x")).build()).build();
            assertThat(GherkinDocument.parse("").addFeature(shop).text())
                    .isEqualTo("Feature: New\n\n  Scenario: S\n    Given x\n");

            Feature extended = Feature.builder().name("B").addTag(Tag.of("Retry", 2))
                    .addScenario(Scenario.builder().name("S").addStep(StepNode.given("x")).build()).build();
            assertThat(GherkinDocument.parse("Feature: A\n  Scenario: S\n    Given x").addFeature(extended).text())
                    .isEqualTo("""
                            Feature: A
                              Scenario: S
                                Given x

                            # extended: true
                            @Retry(2)
                            Feature: B

                              Scenario: S
                                Given x
                            """);

            String three = """
                    Feature: A
                      Scenario: S
                        Given x

                    Feature: B
                      Scenario: S
                        Given x

                    Feature: C
                      Scenario: S
                        Given x
                    """;
            assertThat(GherkinDocument.parse(three).removeFeature("B").text())
                    .isEqualTo("Feature: A\n  Scenario: S\n    Given x\n\nFeature: C\n  Scenario: S\n    Given x\n");
        }

        @Test
        void aFeatureIsAddedToAnEmptyBlankOrUnfinishedDocument() {
            Feature added = Feature.builder().name("New")
                    .addScenario(Scenario.builder().name("S").addStep(StepNode.given("x")).build()).build();
            String alone = "Feature: New\n\n  Scenario: S\n    Given x\n";

            assertThat(GherkinDocument.parse("").addFeature(added).text()).isEqualTo(alone);
            assertThat(GherkinDocument.parse("  \n").addFeature(added).text()).isEqualTo(alone);
            assertThat(GherkinDocument.parse("Feature: A\n  Scenario: S\n    Given a").addFeature(added).text())
                    .as("after a last line with no line break").isEqualTo("Feature: A\n  Scenario: S\n    Given a\n\n" + alone);
        }

        @Test
        void anAddedFeatureGetsTheHeaderLinesItNeeds() {
            Feature extended = Feature.builder().name("Ext").addTag(Tag.of("Retry", 2))
                    .addScenario(Scenario.builder().name("S").addStep(StepNode.given("x")).build()).build();
            Feature english = Feature.builder().name("New")
                    .addScenario(Scenario.builder().name("S").addStep(StepNode.given("x")).build()).build();

            assertThat(GherkinDocument.parse("Feature: A\n  Scenario: S\n    Given a\n").addFeature(extended).text())
                    .endsWith("\n\n# extended: true\n@Retry(2)\nFeature: Ext\n\n  Scenario: S\n    Given x\n");
            String portuguese = "# language: pt\nFuncionalidade: A\n  Cenário: S\n    Dado a\n";
            GherkinDocument mixed = GherkinDocument.parse(portuguese, TestDialects.all()).addFeature(english);
            assertThat(mixed.text()).isEqualTo(portuguese
                    + "\n# language: en\nFeature: New\n\n  Scenario: S\n    Given x\n");
            assertThat(mixed.errors()).isEmpty();
        }

        @Test
        void anAddedScenarioGoesBeforeTheRulesAndAnAddedRuleAfterEverything() {
            String withRules = "Feature: F\n  Scenario: A\n    Given a\n\n  Rule: R\n    Scenario: B\n      Given b\n";
            Scenario c = Scenario.builder().name("C").addStep(StepNode.given("c")).build();
            Rule r2 = Rule.builder().name("R2").addScenario(Scenario.builder().name("D").addStep(StepNode.given("d"))
                    .build()).build();

            assertThat(edit(withRules, feature -> feature.addScenario(c))).isEqualTo("""
                    Feature: F
                      Scenario: A
                        Given a

                      Scenario: C
                        Given c

                      Rule: R
                        Scenario: B
                          Given b
                    """);
            assertThat(edit("Feature: F\n  Some words\n", feature -> feature.addRule(r2))).isEqualTo("""
                    Feature: F
                      Some words

                      Rule: R2

                        Scenario: D
                          Given d
                    """);
        }

        @Test
        void anEditThatChangesNothingKeepsTheDocument() {
            GherkinDocument document = GherkinDocument.parse("Feature: F\n  Scenario: S\n    Given x\n");
            assertThat(document.apply(List.of())).isSameAs(document);
            assertThat(document.editFeature(0, feature -> feature)).isSameAs(document);
        }
    }

    @Test
    void formattingKeepsTheLineSeparatorOfTheText() {
        String crlf = "Feature: F\r\n  Scenario: S\r\n      Given x\r\n";

        assertThat(GherkinDocument.parse(crlf).format()).isEqualTo("Feature: F\r\n\r\n  Scenario: S\r\n    Given x\r\n");
        assertThat(DefaultGherkin.standard().format(crlf))
                .isEqualTo("Feature: F\r\n\r\n  Scenario: S\r\n    Given x\r\n");
    }

    @Test
    void removingMultiLineTagAndTagOnItsClosingLineProducesValidEdits() {
        String text = """
                # extended: true
                Feature: F
                  @Foo(
                    a = 1
                  ) @Foo(2)
                  Scenario: S
                    Given x
                """;
        String edited = editScenario(text, scenario -> scenario.removeTag("@Foo"));
        assertThat(edited).isEqualTo("# extended: true\nFeature: F\n  Scenario: S\n    Given x\n");
    }
}
