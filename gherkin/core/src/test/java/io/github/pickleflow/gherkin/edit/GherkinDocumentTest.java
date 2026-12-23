package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.TestDialects;
import io.github.pickleflow.gherkin.api.Gherkin;
import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GherkinDocumentTest {

    @Test
    void preservesFormattingCommentsAliasesCrlfAndSingleQuotes() {
        String source = """
                # extended: true
                # file header comment
                @Owner('team-a')
                Ability:   Order   Lifecycle \s

                    Background: Initial state
                        Given a seeded catalog

                    Example: Untouched stays messy
                        Given items:
                            |a|  bb|
                            |ccc|d|


                    @smoke @fast   # inline tag comment
                    Scenario Template:   Checkout   <method>
                        Given a cart with:
                            |item|qty|
                            |book|1|
                        When paying with <method>

                        Examples: Methods
                            | method | fee |
                            | card   | 1   |
                """.replace("\n", "\r\n");

        GherkinDocument updated = GherkinDocument.parse(source)
                .editFeature("Order   Lifecycle", feature -> feature
                        .editScenario("Checkout   <method>", scenario -> scenario
                                .editStep(0, step -> step.setCell(1, 0, "notebook"))));

        String expected = """
                # extended: true
                # file header comment
                @Owner('team-a')
                Ability:   Order   Lifecycle \s

                    Background: Initial state
                        Given a seeded catalog

                    Example: Untouched stays messy
                        Given items:
                            |a|  bb|
                            |ccc|d|


                    @smoke @fast   # inline tag comment
                    Scenario Template:   Checkout   <method>
                        Given a cart with:
                            | item     | qty |
                            | notebook | 1   |
                        When paying with <method>

                        Examples: Methods
                            | method | fee |
                            | card   | 1   |
                """.replace("\n", "\r\n");

        assertThat(updated.text()).isEqualTo(expected);
        assertThat(updated.errors()).isEmpty();
    }

    @Test
    void renamesAndEditsTagsOnFeatureRuleBackgroundScenarioAndExamples() {
        String source = """
                Feature: Old Feature

                  @fast @SLOW @fast
                  Scenario: Old Scenario
                    Given step one

                    Examples: Old Examples
                      | a |
                      | 1 |
                """;

        Tag retry = Tag.of("Retry", Map.of("times", 3));
        GherkinDocument updated = GherkinDocument.parse(source)
                .editFeature(0, feature -> feature
                        .rename("New Feature")
                        .addTag(retry)
                        .editScenario(0, scenario -> scenario
                                .rename("New Scenario")
                                .removeTag("FAST")
                                .putTag(Tag.of("Owner", "qa"))
                                .putTag(Tag.of("SLOW"))
                                .addTag(Tag.of("regression"))
                                .editExamples("Old Examples", examples -> examples
                                        .rename("New Examples")
                                        .addTag(Tag.of("matrix"))
                                        .putTag(Tag.of("matrix"))
                                        .removeTag("@matrix"))))
                .editFeature("New Feature", feature -> feature
                        .addRule(Rule.builder()
                                .name("Initial Rule")
                                .background(Background.builder().name("Rule Init")
                                        .addStep(StepNode.given("rule ready")).build())
                                .addScenario(Scenario.builder().name("In Rule")
                                        .addStep(StepNode.then("ok")).build())
                                .build())
                        .editRule(0, rule -> rule
                                .rename("Renamed Rule")
                                .addTag(Tag.of("ruleTag"))
                                .putTag(Tag.of("ruleTag"))
                                .editBackground(bg -> bg
                                        .rename("Updated Rule Init")
                                        .addStep(StepNode.and("more setup")))
                                .editScenario("In Rule", s -> s.addTag(Tag.of("nested")))
                                .removeTag("ruleTag")));

        String text = updated.text();
        assertThat(text).startsWith("# extended: true\n@Retry(times = 3)\nFeature: New Feature");
        assertThat(text).contains("@SLOW\n  @Owner(\"qa\")\n  @regression\n  Scenario: New Scenario");
        assertThat(text).contains("Examples: New Examples");
        assertThat(text).doesNotContain("@fast").doesNotContain("@matrix").doesNotContain("@ruleTag");
        assertThat(text).contains("Rule: Renamed Rule");
        assertThat(text).contains("Background: Updated Rule Init");
        assertThat(text).contains("And more setup");
        assertThat(text).contains("@nested\n    Scenario: In Rule");
        assertThat(updated.errors()).isEmpty();
    }

    @Test
    void upgradesExtendedFalseAndPreservesBomWhenPromotingFeature() {
        String withFalse = """
                # extended: false
                Feature: Standard
                  Scenario: S
                    Given something
                """;
        GherkinDocument promotedFalse = GherkinDocument.parse(withFalse)
                .editFeature(0, f -> f.addTag(Tag.of("Retry", 2)));
        assertThat(promotedFalse.text()).isEqualTo("""
                # extended: true
                @Retry(2)
                Feature: Standard
                  Scenario: S
                    Given something
                """);

        String withBom = "\uFEFFFeature: BomFeature\n  Scenario: S\n    Given a\n";
        GherkinDocument promotedBom = GherkinDocument.parse(withBom)
                .editFeature(0, f -> f.addTag(Tag.of("Owner", "ops")));
        assertThat(promotedBom.text()).isEqualTo(
                "\uFEFF# extended: true\n@Owner(\"ops\")\nFeature: BomFeature\n  Scenario: S\n    Given a\n");
    }

    @Test
    void editsStepsKeywordsTablesAndCommentedTables() {
        String source = """
                Feature: Tables

                  Scenario: Untouched
                    Given a raw table
                      | x   | y |
                      |  z|w |

                  Scenario: Commented
                    Given users
                      | name | role |
                      # keep this note
                      | ada  | dev  |
                      | lin  | qa   |
                      | grace | admin |

                  Scenario Outline: Param
                    When using <v>

                    Examples: E
                      | v | k |
                      # first group
                      | 1 | a |
                      | 2 | b |
                      | 3 | c |
                """;

        GherkinDocument doc = GherkinDocument.parse(source)
                .editFeature(0, f -> f
                        .editScenario("Commented", s -> s
                                .editStep(0, step -> step
                                        .setKeyword("*")
                                        .setText("updated users")
                                        .setCell(1, 1, "architect")
                                        .removeRow(2)
                                        .addRow(List.of("tim", "ops"))))
                        .editScenario("Param", s -> s
                                .editStep(0, step -> step.setKeyword(StepKeyword.THEN))
                                .editExamples(0, ex -> ex
                                        .setCell(0, 1, "alpha")
                                        .removeRow(1)
                                        .addRow(List.of("4", "d")))));

        assertThat(doc.text()).isEqualTo("""
                Feature: Tables

                  Scenario: Untouched
                    Given a raw table
                      | x   | y |
                      |  z|w |

                  Scenario: Commented
                    * updated users
                      | name  | role      |
                      # keep this note
                      | ada   | architect |
                      | grace | admin     |
                      | tim   | ops       |

                  Scenario Outline: Param
                    Then using <v>

                    Examples: E
                      | v | k     |
                      # first group
                      | 1 | alpha |
                      | 3 | c     |
                      | 4 | d     |
                """);
        assertThat(doc.errors()).isEmpty();
    }

    @Test
    void editsBackgroundStepsAddsDataTablesAndDocStrings() {
        String source = """
                Feature: Steps

                  Background: Prep
                    Given clean state
                    And cache off

                  Scenario: Flow
                    When run
                """;

        GherkinDocument updated = GherkinDocument.parse(source)
                .editFeature(0, f -> f
                        .editBackground(bg -> bg
                                .removeStep(1)
                                .addStep(StepNode.builder()
                                        .keyword(StepKeyword.AND)
                                        .text("config loaded:")
                                        .dataTable(DataTable.of(List.of(
                                                List.of("key", "value"),
                                                List.of("env", "test"))))
                                        .build()))
                        .editScenario(0, s -> s
                                .addStep(StepNode.builder()
                                        .keyword(StepKeyword.THEN)
                                        .text("payload equals:")
                                        .docString(DocString.of("json", "{\"ok\":true}"))
                                        .build())
                                .removeStep(0)));

        assertThat(updated.text()).isEqualTo("""
                Feature: Steps

                  Background: Prep
                    Given clean state
                    And config loaded:
                      | key | value |
                      | env | test  |

                  Scenario: Flow
                    Then payload equals:
                      \"\"\"json
                      {"ok":true}
                      \"\"\"
                """);
        assertThat(updated.errors()).isEmpty();
    }

    @Test
    void insertsScenarioBeforeRulesAndSeparatesAdjacentFeatures() {
        String twoFeatures = """
                Feature: First
                  Scenario: One
                    Given a

                  Rule: R1
                    Scenario: Inside Rule
                      Given b

                Feature: Second
                  Scenario: Two
                    Given c
                """;

        GherkinDocument updated = GherkinDocument.parse(twoFeatures)
                .editFeature("First", f -> f
                        .addScenario(Scenario.builder().name("Inserted").addStep(StepNode.given("x")).build())
                        .editRule(0, r -> r.addScenario(Scenario.builder().name("TwoInRule")
                                .addStep(StepNode.given("y")).build())));

        assertThat(updated.text()).isEqualTo("""
                Feature: First
                  Scenario: One
                    Given a

                  Scenario: Inserted
                    Given x

                  Rule: R1
                    Scenario: Inside Rule
                      Given b

                    Scenario: TwoInRule
                      Given y

                Feature: Second
                  Scenario: Two
                    Given c
                """);

        // Tightly adjacent first feature without blank line between feature 1 and feature 2
        String tightFeatures = """
                Feature: Alpha
                  Scenario: A1
                    Given a
                Feature: Beta
                  Scenario: B1
                    Given b
                """;
        GherkinDocument separated = GherkinDocument.parse(tightFeatures)
                .editFeature("Alpha", f -> f
                        .addScenario(Scenario.builder().name("A2").addStep(StepNode.given("a2")).build()));
        assertThat(separated.text()).isEqualTo("""
                Feature: Alpha
                  Scenario: A1
                    Given a

                  Scenario: A2
                    Given a2

                Feature: Beta
                  Scenario: B1
                    Given b
                """);
        assertThat(separated.errors()).isEmpty();
    }

    @Test
    void addsAndRemovesFeaturesAndHandlesDialects() {
        Gherkin gherkin = DefaultGherkin.builder()
                .dialects(TestDialects.all())
                .build();

        GherkinDocument doc = GherkinDocument.parse("", gherkin)
                .addFeature(Feature.builder()
                        .language("en")
                        .name("First")
                        .addScenario(Scenario.builder().name("S1").addStep(StepNode.given("one")).build())
                        .build())
                .addFeature(Feature.builder()
                        .language("en")
                        .name("Second")
                        .addScenario(Scenario.builder().name("S2").addStep(StepNode.given("two")).build())
                        .build())
                .addFeature(Feature.builder()
                        .language("pt")
                        .name("Terceira")
                        .addScenario(Scenario.builder().name("C1").addStep(StepNode.given("um")).build())
                        .build())
                .addFeature(Feature.builder()
                        .language("en")
                        .name("Fourth")
                        .addScenario(Scenario.builder().name("S4").addStep(StepNode.given("four")).build())
                        .build());

        assertThat(doc.text()).isEqualTo("""
                Feature: First

                  Scenario: S1
                    Given one

                Feature: Second

                  Scenario: S2
                    Given two

                # language: pt
                Funcionalidade: Terceira

                  Cenário: C1
                    Dado um

                # language: en
                Feature: Fourth

                  Scenario: S4
                    Given four
                """);

        List<Feature> parsed = gherkin.parse(doc.text(), null);
        assertThat(parsed).extracting(Feature::language).containsExactly("en", "en", "pt", "en");

        GherkinDocument removed = doc
                .removeFeature("Second")
                .removeFeature(0);
        assertThat(removed.text()).doesNotContain("Feature: First").doesNotContain("Feature: Second");
        assertThat(removed.text()).contains("Funcionalidade: Terceira").contains("Feature: Fourth");
    }

    @Test
    void removesScenariosRulesAndExamplesCleanlyAndSupportsFormatAndRawEdits() {
        String source = """
                Feature: Cleanup

                  Scenario: Keep
                    Given ok

                  Scenario: DropMe
                    Given bye

                    Examples: Ex1
                      | a |
                      | 1 |

                    Examples: Ex2
                      | b |
                      | 2 |

                  Rule: Temporary
                    Scenario: InTemp
                      Given gone
                """;

        GherkinDocument edited = GherkinDocument.parse(source)
                .editFeature(0, f -> f
                        .editScenario("DropMe", s -> s.removeExamples(0))
                        .removeScenario("DropMe")
                        .removeRule("Temporary"));

        assertThat(edited.text()).doesNotContain("DropMe").doesNotContain("Temporary").contains("Scenario: Keep");
        assertThat(edited.apply(TextEdit.replace(0, 7, "Feature")).text()).isEqualTo(edited.text());
        assertThat(edited.format(GherkinFormatter.Options.DEFAULT.withIndent("    ")))
                .contains("    Scenario: Keep\n        Given ok");
    }

    @Test
    void rejectsInvalidEditsAndMissingTargets() {
        String source = """
                # extended: true
                Feature: Checks

                  Scenario: Only
                    Given single step
                      | a | b |
                      | 1 | 2 |

                    Examples: Ex
                      | x |
                      | 1 |
                """;
        GherkinDocument doc = GherkinDocument.parse(source);

        assertThatThrownBy(() -> doc.editFeature(1, f -> f)).isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature("Missing", f -> f)).isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.rename("Line\nBreak")))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.addTag(Tag.of("bad(name)"))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s.editStep(9, st -> st))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s
                .editStep(0, st -> st.setCell(0, 99, "v")))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editRule(0, r -> r)))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editBackground(b -> b)))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s
                .editStep(0, st -> st.setKeyword("Given\nNow")))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s
                .editStep(0, st -> st.setText("multi\nline")))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s
                .editStep(0, st -> st.addRow(List.of("only-one"))))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s
                .editExamples(0, ex -> ex.removeRow(5)))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.editScenario(0, s -> s
                .editExamples(0, ex -> ex.setCell(-1, 0, "v")))))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.addTag("@unclosed(")))
                .isInstanceOf(GherkinException.class);
        assertThatThrownBy(() -> doc.editFeature(0, f -> f.addTag("   ")))
                .isInstanceOf(GherkinException.class);
    }

    @Test
    void recordsMinimalTextEditsRelativeToOriginalTextAcrossChainedAndOverlappingEdits() {
        String source = """
                Feature: Billing
                  Scenario: Card
                    Given items
                      | sku | qty |
                      | a   | 1   |
                      | b   | 2   |
                  Scenario: Cash
                    Given coins
                """;

        GherkinDocument single = GherkinDocument.parse(source)
                .editFeature(0, f -> f.rename("Orders"));
        assertThat(TextEdit.apply(source, single.edits())).isEqualTo(single.text());
        assertThat(single.edits()).hasSize(1);

        // Chained overlapping/touching edits at offset 0 (promote + insert tag) + table rewrites + revert
        GherkinDocument chained = GherkinDocument.parse(source)
                .editFeature(0, f -> f
                        .addTag("@Retry(3)")
                        .addTag("@Jira(\"PAY-402\")")
                        .editScenario("Card", s -> s
                                .addTag("@smoke")
                                .editStep(0, st -> st
                                        .setCell(1, 0, "alpha-longest")
                                        .setCell(1, 1, "10")
                                        .addRow(List.of("c", "3"))
                                        .removeRow(2)))
                        .editScenario("Cash", s -> s.addTag("@fast").removeTag("fast")));

        assertThat(chained.edits()).isNotEmpty();
        assertThat(TextEdit.apply(source, chained.edits())).isEqualTo(chained.text());
        // Edits strictly non-overlapping and sorted; "@fast" added and removed leaves Scenario: Cash untouched
        for (int i = 1; i < chained.edits().size(); i++) {
            assertThat(chained.edits().get(i).offset()).isGreaterThanOrEqualTo(chained.edits().get(i - 1).end());
        }
        assertThat(chained.text()).contains("  Scenario: Cash\n    Given coins\n");

        // Reverting back to exact original text collapses edits() to empty
        GherkinDocument reverted = GherkinDocument.parse(source)
                .editFeature(0, f -> f.rename("Tmp").rename("Billing"));
        assertThat(reverted.text()).isEqualTo(source);
        assertThat(reverted.edits()).isEmpty();
    }

    @Test
    void acceptsExtendedGherkinTagStringsAndMatchesVocabularyAliases() {
        TagType retry = new TagType("com.acme.Retry", "Retry", List.of("Retentar"), "Retries flaky scenarios",
                List.of(MetaTarget.SCENARIO), false, "", List.of());
        GherkinVocabulary vocabulary = GherkinVocabulary.standard().toBuilder()
                .tagType(retry)
                .build();

        String source = """
                # extended: true
                Feature: Aliases

                  @Retentar(2)
                  Scenario: One
                    Given a step

                  @Retentar(3)
                  Scenario: Two
                    Given another step
                """;

        GherkinDocument updated = GherkinDocument.parse(source, vocabulary)
                .editFeature(0, f -> f
                        .addTag(" smoke ")
                        .putTag("@Jira(key = \"PAY-402\", synced = true)")
                        .editScenario("One", s -> s.putTag("@Retry(maxAttempts = 5)"))
                        .editScenario("Two", s -> s.removeTag("Retry")));

        assertThat(updated.text()).contains("@smoke\n@Jira(key = \"PAY-402\", synced = true)\nFeature: Aliases");
        assertThat(updated.text()).contains("@Retry(maxAttempts = 5)\n  Scenario: One");
        assertThat(updated.text()).doesNotContain("@Retentar");
        assertThat(TextEdit.apply(source, updated.edits())).isEqualTo(updated.text());
        assertThat(updated.errors()).isEmpty();
    }

    @Test
    void editsAllScenariosMatchingQueryAcrossTopLevelAndRules() {
        String source = """
                @billing
                Feature: Checkout

                  @smoke
                  Scenario: Card payment
                    Given a card

                  @smoke @wip
                  Scenario: Work in progress
                    Given draft

                  Rule: Refunds
                    @smoke
                    Scenario: Refund card
                      Given a paid order

                    @manual
                    Scenario: Manual refund
                      Given operator
                """;

        GherkinDocument updated = GherkinDocument.parse(source)
                .editScenarios("@billing and @smoke and not @wip", s -> s
                        .addTag("@Jira(\"PAY-402\")")
                        .addStep(StepNode.then("audited")))
                .editScenarios(Queries.parse("@missing"), s -> s.rename("ShouldNotHappen"));

        assertThat(updated.text()).contains("@smoke\n  @Jira(\"PAY-402\")\n  Scenario: Card payment");
        assertThat(updated.text()).contains("@smoke @wip\n  Scenario: Work in progress");
        assertThat(updated.text()).doesNotContain("@Jira(\"PAY-402\")\n  Scenario: Work in progress");
        assertThat(updated.text()).contains("@smoke\n    @Jira(\"PAY-402\")\n    Scenario: Refund card");
        assertThat(updated.text()).contains("Then audited");
        assertThat(updated.text()).doesNotContain("ShouldNotHappen");
        assertThat(TextEdit.apply(source, updated.edits())).isEqualTo(updated.text());
        assertThat(updated.errors()).isEmpty();
    }

    @Test
    void setCellEscapesCarriageReturns() {
        String source = """
                Feature: Tables
                  Scenario: S
                    Given data:
                      | col |
                      | old |
                """;
        GherkinDocument updated = GherkinDocument.parse(source)
                .editFeature(0, f -> f.editScenario(0, s -> s.editStep(0, step -> step.setCell(1, 0, "a\rb"))));
        assertThat(updated.text()).contains("| a\\rb |");
    }
}
