package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.tag.TagContext;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.BOOLEAN;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.CHAR;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.CLASS;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.DOUBLE;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.INT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.LONG;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/** What editors and language servers build on, besides parsing: lints, outline, completion context, highlights. */
class EditorSupportTest {

    private static final TagType OWNER = tagType("Owner")
            .targets(MetaTarget.FEATURE, MetaTarget.SCENARIO)
            .attribute("team", AttributeType.of(STRING))
            .attribute("tier", AttributeType.of(INT), 3)
            .build();

    private static final TagType LOCK = tagType("Lock")
            .attribute("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")), "WRITE")
            .attribute("value", AttributeType.of(STRING), "")
            .build();

    private static final TagType TIMEOUT = tagType("Timeout")
            .attribute("value", AttributeType.of(LONG), 10000L)
            .build();

    /** Portuguese and Spanish are opt-in; these tests use them. */
    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder().dialects(TestDialects.all())
            .tagTypes(List.of(OWNER, LOCK, TIMEOUT)).build();

    private static List<String> marked(String text, List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(d -> d.problem() + " " + text.substring(d.offset(), d.end())).toList();
    }

    @Nested
    class Lints {

        @Test
        void warnsOfAnnotationTagsWithoutTheExtendedHeader() {
            String plain = "@Timeout(3) @smoke\nFeature: F\n  @Lock(\"db\")\n  Scenario: S\n    Given a\n";
            assertThat(marked(plain, LANGUAGE.diagnostics(LANGUAGE.parse(plain)))).containsExactly(
                    "EXTENDED_SYNTAX_WITHOUT_HEADER @Timeout(3) @smoke", "EXTENDED_SYNTAX_WITHOUT_HEADER @Lock(\"db\")");
            String extended = "# extended: true\n" + plain;
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(extended))).isEmpty();
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse("@smoke @wip\nFeature: F\n  Scenario: S\n    Given a\n")))
                    .isEmpty();
        }

        @Test
        void warnsOfMissingNamesRepeatedFeaturesAndEmptyScenarios() {
            String text = """
                    Feature: Checkout
                      Scenario: Pays
                        Given a cart
                      Rule:
                        Scenario:

                    Feature: Checkout
                      Scenario: Refunds
                        Given a payment
                    Feature:
                    """;
            List<Diagnostic> diagnostics = LANGUAGE.diagnostics(LANGUAGE.parse(text));
            assertThat(marked(text, diagnostics)).containsExactly("NAME_MISSING Rule:", "NAME_MISSING Scenario:",
                    "SCENARIO_WITHOUT_STEPS Scenario:", "FEATURE_NAME_REPEATED Checkout", "NAME_MISSING Feature:");
            assertThat(diagnostics).extracting(Diagnostic::severity).containsOnly(Diagnostic.Severity.WARNING);
            assertThat(diagnostics).extracting(d -> d.problem().group()).containsOnly(Problem.Group.LINT);
            assertThat(diagnostics.get(1).arguments()).containsEntry("element", "scenario");
            Diagnostic repeated = diagnostics.get(3);
            assertThat(text.substring(repeated.related().get(0).offset(), repeated.related().get(0).end()))
                    .isEqualTo("Feature: Checkout");
        }

        @Test
        void warnsOfATextWithNoFeature() {
            String text = "# only a comment\n";
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(text))).extracting(Diagnostic::problem)
                    .containsExactly(Problem.NO_FEATURE);
        }

        @Test
        void warnsOfScenarioOutlinesWithoutExamples() {
            String text = """
                    Feature: Checkout
                      Scenario Outline: Pay <kind>
                        Given a <kind> cart
                      Rule: Refunds
                        Scenario Outline:
                          Given a refund
                      Scenario Outline: Complete
                        Given a cart
                        Examples:
                          | a |
                          | 1 |
                      Scenario: Regular
                        Given a cart
                    """;
            List<Diagnostic> diagnostics = LANGUAGE.diagnostics(LANGUAGE.parse(text));
            assertThat(marked(text, diagnostics)).containsExactly(
                    "OUTLINE_WITHOUT_EXAMPLES Scenario Outline: Pay <kind>",
                    "NAME_MISSING Scenario Outline:",
                    "OUTLINE_WITHOUT_EXAMPLES Scenario Outline:");
            assertThat(diagnostics.get(0).severity()).isEqualTo(Diagnostic.Severity.WARNING);
            assertThat(diagnostics.get(0).problem().group()).isEqualTo(Problem.Group.LINT);
            assertThat(diagnostics.get(0).arguments()).containsEntry("name", "Pay <kind>");
            assertThat(diagnostics.get(2).arguments()).containsEntry("name", "");
        }
    }

    @Test
    void reportsTagValuesAtTheAttribute() {
        String text = """
                # extended: true
                @Owner(tier = "high", team = "core")
                Feature: F
                  @Lock(mode = SOMETIMES) @Timeout("soon") @Owner(tier = 1)
                  Scenario: S
                    Given a
                """;
        List<Diagnostic> diagnostics = LANGUAGE.diagnostics(LANGUAGE.parse(text));
        assertThat(marked(text, diagnostics)).containsExactly("META_TAG_ATTRIBUTE_INVALID \"high\"",
                "META_TAG_ATTRIBUTE_INVALID SOMETIMES", "META_TAG_ATTRIBUTE_INVALID \"soon\"",
                "META_TAG_ATTRIBUTE_MISSING @Owner(tier = 1)");
        assertThat(diagnostics.get(1).arguments()).containsEntry("attribute", "mode").containsEntry("expected", "Mode")
                .containsEntry("found", "SOMETIMES");
        assertThat(diagnostics.get(1).list("allowed")).containsExactly("READ", "WRITE");
        assertThat(diagnostics.get(1).message())
                .isEqualTo("Attribute 'mode' of @Lock must be one of [READ, WRITE], not 'SOMETIMES'");
        assertThat(diagnostics.get(3).message()).isEqualTo("Meta tag @Owner is missing required attribute 'team'");
    }

    @Test
    void foldsAndOutlinesTheStructure() {
        String text = """
                # extended: true
                @Owner(
                  team = "core"
                )
                Feature: Checkout
                  Shoppers pay.
                  More text.

                  @Lock("db")
                  Scenario Outline: Pays <kind>
                    Given a cart:
                      | sku |
                      | A   |

                    Examples: Kinds
                      | kind |
                      | card |
                """;
        SyntaxTree tree = LANGUAGE.parse(text);
        List<DocumentOutline.Fold> folds = DocumentOutline.folds(tree);
        assertThat(folds).extracting(
                DocumentOutline.Fold::kind,
                fold -> tree.line(fold.offset()),
                fold -> tree.line(fold.end())
        ).containsExactly(
                tuple(NodeKind.TAGS, 2, 4),
                tuple(NodeKind.FEATURE, 5, 17),
                tuple(NodeKind.DESCRIPTION, 6, 7),
                tuple(NodeKind.SCENARIO, 10, 17),
                tuple(NodeKind.DATA_TABLE, 12, 13),
                tuple(NodeKind.EXAMPLES, 15, 17),
                tuple(NodeKind.DATA_TABLE, 16, 17)
        );
        assertThat(folds).extracting(fold -> text.substring(fold.offset(), fold.end()))
                .containsExactly(
                        "@Owner(\n  team = \"core\"\n)",
                        text.substring(text.indexOf("Feature: Checkout")).stripTrailing(),
                        "Shoppers pay.\n  More text.",
                        text.substring(text.indexOf("Scenario Outline: Pays <kind>")).stripTrailing(),
                        "| sku |\n      | A   |",
                        text.substring(text.indexOf("Examples: Kinds")).stripTrailing(),
                        "| kind |\n      | card |"
                );

        DocumentOutline.Symbol feature = DocumentOutline.symbols(tree).get(0);
        assertThat(feature.name()).isEqualTo("Checkout");
        assertThat(text.substring(feature.nameOffset(), feature.nameEnd())).isEqualTo("Checkout");
        assertThat(feature.children()).extracting(DocumentOutline.Symbol::kind, DocumentOutline.Symbol::name)
                .containsExactly(tuple(NodeKind.TAG, "@Owner"), tuple(NodeKind.SCENARIO, "Pays <kind>"));
        DocumentOutline.Symbol outline = feature.children().get(1);
        assertThat(outline.keyword()).isEqualTo("Scenario Outline");
        assertThat(outline.children()).extracting(DocumentOutline.Symbol::kind, DocumentOutline.Symbol::name)
                .containsExactly(tuple(NodeKind.TAG, "@Lock"), tuple(NodeKind.EXAMPLES, "Kinds"));

        assertThat(DocumentOutline.runTargets(tree)).extracting(DocumentOutline.RunTarget::kind,
                DocumentOutline.RunTarget::line).containsExactly(tuple(NodeKind.FEATURE, 5), tuple(NodeKind.SCENARIO, 10),
                tuple(NodeKind.EXAMPLES, 15), tuple(NodeKind.ROW, 17));
        assertThat(DocumentOutline.runTargetAt(tree, 17)).get().extracting(DocumentOutline.RunTarget::kind)
                .isEqualTo(NodeKind.ROW);
        assertThat(DocumentOutline.runTargetAt(tree, 11)).get().extracting(DocumentOutline.RunTarget::kind)
                .isEqualTo(NodeKind.SCENARIO);
    }

    @Test
    void foldsExcludeTagsTrailingWhitespaceAndEmptyTaggedHeaders() {
        String emptyTagged = """
                # extended: true
                @Owner(
                  team = "core"
                )
                Feature: Empty
                """;
        SyntaxTree emptyFeatureTree = LANGUAGE.parse(emptyTagged);
        assertThat(DocumentOutline.folds(emptyFeatureTree)).extracting(
                DocumentOutline.Fold::kind,
                fold -> emptyFeatureTree.line(fold.offset()),
                fold -> emptyFeatureTree.line(fold.end())
        ).containsExactly(tuple(NodeKind.TAGS, 2, 4));

        String emptyTaggedScenario = """
                # extended: true
                Feature: F
                  @Owner(
                    team = "core"
                  )
                  Scenario: Empty

                  @smoke
                  Scenario: AlsoEmpty
                """;
        SyntaxTree emptyScenarioTree = LANGUAGE.parse(emptyTaggedScenario);
        assertThat(DocumentOutline.folds(emptyScenarioTree)).extracting(
                DocumentOutline.Fold::kind,
                fold -> emptyScenarioTree.line(fold.offset()),
                fold -> emptyScenarioTree.line(fold.end())
        ).containsExactly(
                tuple(NodeKind.FEATURE, 2, 9),
                tuple(NodeKind.TAGS, 3, 5)
        );

        String unclosedSingleLine = "# extended: true\n@Owner(\"unclosed\n";
        SyntaxTree singleLineTree = LANGUAGE.parse(unclosedSingleLine);
        assertThat(DocumentOutline.folds(singleLineTree)).isEmpty();

        String unclosedMultiLine = "# extended: true\n@Owner(\"line1\nline2\n";
        SyntaxTree multiLineTree = LANGUAGE.parse(unclosedMultiLine);
        assertThat(DocumentOutline.folds(multiLineTree)).extracting(
                DocumentOutline.Fold::kind,
                fold -> multiLineTree.line(fold.offset()),
                fold -> multiLineTree.line(fold.end())
        ).containsExactly(tuple(NodeKind.TAGS, 2, 3));

        String blankDocString = "Feature: F\n  Scenario: S\n    Given x\n      \"\"\"\n      \n";
        SyntaxTree blankDocTree = LANGUAGE.parse(blankDocString);
        assertThat(DocumentOutline.folds(blankDocTree)).extracting(
                DocumentOutline.Fold::kind,
                fold -> blankDocTree.line(fold.offset()),
                fold -> blankDocTree.line(fold.end())
        ).containsExactly(
                tuple(NodeKind.FEATURE, 1, 4),
                tuple(NodeKind.SCENARIO, 2, 4)
        );
    }

    @Test
    void listsOutlineParametersAndTheirColumns() {
        String text = """
                Feature: F
                  Scenario Outline: Pays by <method>
                    Given <amount> by <method>

                    Examples:
                      | method | amount |
                      | card   | 10     |
                  Scenario Outline: Draft for <who>
                    Given <who> waits
                """;
        SyntaxTree tree = LANGUAGE.parse(text);
        List<SyntaxNode> outlines = ScenarioOutlines.all(tree);
        assertThat(outlines).hasSize(2);
        SyntaxNode pays = ScenarioOutlines.at(tree, text.indexOf("<amount>")).orElseThrow();
        assertThat(ScenarioOutlines.columns(tree, pays)).extracting(ScenarioOutlines.Column::name)
                .containsExactly("method", "amount");
        ScenarioOutlines.Column amount = ScenarioOutlines.columns(tree, pays, "amount").get(0);
        assertThat(text.substring(amount.offset(), amount.end())).isEqualTo("amount");
        assertThat(ScenarioOutlines.parameters(tree, outlines.get(1))).extracting(OutlineParameter::name)
                .containsExactly("who", "who");
        assertThat(LANGUAGE.diagnostics(tree)).extracting(Diagnostic::problem)
                .containsExactly(Problem.OUTLINE_WITHOUT_EXAMPLES);
    }

    @Test
    void docStringTypesDifferingOnlyInCaseAreListedOnce() {
        GherkinLanguage configured = GherkinLanguage.builder().docStringTypes(List.of("json", "JSON", " Json ", "xml"))
                .build();
        assertThat(configured.docStringTypes()).containsExactly("json", "xml");
    }

    @Nested
    class TagContexts {

        /** The context at the {@code |} of a tag line of an extended feature. */
        private TagContext at(String tagLine) {
            int cursor = tagLine.indexOf('|');
            String text = "# extended: true\n" + tagLine.replace("|", "") + "\nFeature: F\n";
            SyntaxTree tree = LANGUAGE.parse(text);
            return TagContext.at(tree, "# extended: true\n".length() + cursor).orElseThrow();
        }

        @Test
        void onTheName() {
            TagContext context = at("@Tim|");
            assertThat(context.place()).isEqualTo(TagContext.Place.NAME);
            assertThat(context.prefix()).isEqualTo("Tim");
        }

        @Test
        void whereAnAttributeNameGoes() {
            assertThat(at("@Lock(|").place()).isEqualTo(TagContext.Place.ATTRIBUTE_NAME);
            TagContext typing = at("@Lock(mo|");
            assertThat(typing.place()).isEqualTo(TagContext.Place.ATTRIBUTE_NAME);
            assertThat(typing.prefix()).isEqualTo("mo");
            TagContext next = at("@Owner(team = \"x\", |)");
            assertThat(next.place()).isEqualTo(TagContext.Place.ATTRIBUTE_NAME);
            assertThat(next.given()).isEqualTo(Set.of("team"));
        }

        @Test
        void onAValue() {
            TagContext value = at("@Lock(mode = |");
            assertThat(value.place()).isEqualTo(TagContext.Place.VALUE);
            assertThat(value.attribute()).isEqualTo("mode");
            TagContext typed = at("@Lock(mode = RE|)");
            assertThat(typed.attribute()).isEqualTo("mode");
            assertThat(typed.prefix()).isEqualTo("RE");
            TagContext list = at("@Envs(names = [\"a\", |])");
            assertThat(list.place()).isEqualTo(TagContext.Place.VALUE);
            assertThat(list.attribute()).isEqualTo("names");
        }

        @Test
        void inAnImplicitObject() {
            TagContext start = at("@Owners([{|])");
            assertThat(start.tag().kind()).isEqualTo(NodeKind.OBJECT);
            assertThat(start.place()).isEqualTo(TagContext.Place.ATTRIBUTE_NAME);

            TagContext nextAttr = at("@Owners([{ name = Julia, ac|}])");
            assertThat(nextAttr.tag().kind()).isEqualTo(NodeKind.OBJECT);
            assertThat(nextAttr.place()).isEqualTo(TagContext.Place.ATTRIBUTE_NAME);
            assertThat(nextAttr.prefix()).isEqualTo("ac");
            assertThat(nextAttr.given()).isEqualTo(Set.of("name"));

            TagContext attrValue = at("@Owners([{ name = Julia, access = F|}])");
            assertThat(attrValue.tag().kind()).isEqualTo(NodeKind.OBJECT);
            assertThat(attrValue.place()).isEqualTo(TagContext.Place.VALUE);
            assertThat(attrValue.attribute()).isEqualTo("access");
            assertThat(attrValue.prefix()).isEqualTo("F");

            TagContext deep = at("@Audit(by = { id = U1, meta = { k = v| } })");
            assertThat(deep.tag().kind()).isEqualTo(NodeKind.OBJECT);
            assertThat(deep.place()).isEqualTo(TagContext.Place.VALUE);
            assertThat(deep.attribute()).isEqualTo("k");
            assertThat(deep.prefix()).isEqualTo("v");
        }
    }

    @Test
    void highlightsParametersInsideTheirTokens() {
        String text = """
                # extended: true
                Feature: F
                  @Lock(mode = READ)
                  Scenario Outline: S
                    Given a user for <kind>
                      \"\"\"
                      some
                       text
                      \"\"\"

                    Examples:
                      | kind |
                      | x    |
                """;
        List<Highlights.Highlight> highlights = LANGUAGE.highlights(LANGUAGE.parse(text));
        List<String> runs = highlights.stream().map(h -> h.kind() + " " + text.substring(h.offset(), h.end())).toList();
        assertThat(runs).containsSubsequence("KEYWORD Given", "STEP_TEXT a user for ",
                "OUTLINE_PARAMETER <kind>");
        assertThat(runs).contains("TAG_ATTRIBUTE mode", "WORD READ", "DIRECTIVE # extended: true", "CELL kind");
        assertThat(runs).noneMatch(run -> run.substring(run.indexOf(' ') + 1).isBlank());
        assertThat(highlights).allSatisfy(h -> assertThat(text.substring(h.offset(), h.end())).doesNotContain("\n"));
    }

    @Test
    void indentsByStructure() {
        String text = """
                Feature: F
                  Rule: R
                    @tag
                    Scenario Outline: S
                      Given a
                        | x |
                        \"\"\"
                        text
                        \"\"\"
                      Examples:
                        | k |
                """;
        SyntaxTree tree = LANGUAGE.parse(text);
        assertThat(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)).extracting(line -> Indentation.of(tree, line))
                .containsExactly(0, 1, 2, 2, 3, 4, 4, 4, 4, 3, 4);
        assertThat(List.of(1, 2, 3, 4, 5, 9, 10)).extracting(line -> Indentation.after(tree, line))
                .containsExactly(1, 2, 2, 3, 3, 3, 4);
    }

    @Nested
    class ABlankLineBeingTypedOn {

        /** The indentation of a line typed after the last line of {@code text}, and a blank line if {@code blank}. */
        private String next(String text, boolean blank) {
            String content = text.stripTrailing();
            int last = (int) content.chars().filter(c -> c == '\n').count() + 1;
            int line = last + (blank ? 2 : 1);
            return Indentation.ofBlankLine(LANGUAGE.parse(content + "\n".repeat(line - last + 1)), line, "  ");
        }

        @Test
        void aBlockOpensOneUnitInsideItsKeyword() {
            assertThat(next("Feature: F", false)).isEqualTo("  ");
            assertThat(next("Feature: F\n  Scenario: S", false)).isEqualTo("    ");
            assertThat(next("Feature: F\n  Background:", false)).isEqualTo("    ");
            assertThat(next("Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Examples:", false))
                    .isEqualTo("      ");
            assertThat(next("Feature: F\n   Scenario: S", false)).as("from the column in place").isEqualTo("     ");
        }

        @Test
        void aLineGoesBesideTheContentBeforeIt() {
            assertThat(next("Feature: F\n  Scenario: S\n    Given a", false)).isEqualTo("    ");
            assertThat(next("Feature: F\n  Scenario: S\n    Then c", false)).as("a second outcome").isEqualTo("    ");
            assertThat(next("Feature: F\n  Scenario: S\n    Given a\n      | x |", false)).as("another row")
                    .isEqualTo("      ");
            assertThat(next("Feature: F\n  Scenario: S\n    Given a\n      \"\"\"\n      x\n      \"\"\"", false))
                    .as("the next step, after its DocString").isEqualTo("    ");
            assertThat(next("Feature: F\n  Scenario: S\n        Given a", false)).as("as indented in place")
                    .isEqualTo("        ");
        }

        @Test
        void aBlankLineEndsTheScenarioWhateverItHolds() {
            assertThat(next("Feature: F\n  Scenario: S\n    Given a\n    When b\n    Then c", true)).isEqualTo("  ");
            assertThat(next("Feature: F\n  Scenario: S\n    Given a", true)).as("before its outcome").isEqualTo("  ");
            assertThat(next("Feature: F\n  Scenario: S\n    Given a\n      | x |", true)).as("after a table")
                    .isEqualTo("  ");
            assertThat(next("Feature: F\n  Scenario: S\n    a description", true)).isEqualTo("  ");
            assertThat(next("Feature: F\n  @t\n  Scenario: S\n    Then c", true)).as("tagged").isEqualTo("  ");
            assertThat(next("Feature: F\n  Rule: R\n    Scenario: S\n      Then c", true))
                    .as("the rule's next scenario").isEqualTo("    ");
        }

        @Test
        void scenarioNamesCanBeListedOneAfterAnother() {
            assertThat(next("Feature: F\n  Scenario: S", false)).as("its steps").isEqualTo("    ");
            assertThat(next("Feature: F\n  Scenario: S", true)).as("the next name").isEqualTo("  ");
            assertThat(next("Feature: F\n  Scenario: A\n\n  Scenario: B", true)).isEqualTo("  ");
        }

        @Test
        void anOutlineEndsAtABlankLineToo() {
            String outline = "Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Then b";
            assertThat(next(outline, true)).isEqualTo("  ");
            assertThat(next(outline + "\n    Examples:\n      | x |\n      | 1 |", true)).isEqualTo("  ");
            assertThat(next(outline + "\n    Examples:", false)).as("its table").isEqualTo("      ");
        }

        @Test
        void anOutlineAfterARuleKeepsTheIndentationItIsWrittenWith() {
            // Gherkin puts the outline in the rule, one level deeper than it is written
            String source = """
                    Feature: F
                      Rule: R
                        Scenario: S
                          Then c

                      Scenario Outline: O
                        Given a <x>
                        Examples:
                          | x |
                          | 1 |
                    """;
            assertThat(next(source, false)).as("another row").isEqualTo("      ");
            assertThat(next(source, true)).as("the next scenario").isEqualTo("  ");
        }

        @Test
        void aBackgroundsStepsEndIt() {
            assertThat(next("Feature: F\n  Background:\n    Given a", true)).isEqualTo("  ");
            assertThat(next("Feature: F\n  Rule: R\n    Background:\n      Given a", true)).isEqualTo("    ");
            assertThat(next("Feature: F\n  Background:", true)).as("no step yet").isEqualTo("  ");
        }

        @Test
        void aDocStringKeepsItsIndentation() {
            assertThat(next("Feature: F\n  Scenario: S\n    Then c\n      \"\"\"\n        x", true))
                    .isEqualTo("        ");
        }

        @Test
        void nothingBeforeItIsNoIndentation() {
            assertThat(Indentation.ofBlankLine(LANGUAGE.parse("\n\n"), 2, "  ")).isEmpty();
        }
    }

    @Nested
    class CompletionItems {

        private static final TagType RETRY = tagType("Retry")
                .aliases("Retentar")
                .description("Retries flaky scenarios")
                .targets(MetaTarget.SCENARIO)
                .attribute("attempts", AttributeType.of(INT), 2, "value")
                .attribute("strict", AttributeType.of(BOOLEAN), false)
                .attribute("value", AttributeType.of(INT), 2, "attempts")
                .build();

        private static final TagType USER = tagType("User")
                .description("Audit actor")
                .targets()
                .attribute("value", AttributeType.of(STRING))
                .build();

        private static final TagType AUDIT = tagType("Audit")
                .description("Records audit metadata")
                .targets(MetaTarget.SCENARIO)
                .attribute("by", AttributeType.tagOf("User", USER))
                .build();

        private static final TagType SEVERITY = tagType("Severity")
                .description("Severity tag")
                .targets(MetaTarget.FEATURE, MetaTarget.SCENARIO)
                .attribute("value", AttributeType.enumOf("Level", List.of("LOW", "HIGH")))
                .build();

        private static final TagType LEGACY = tagType("Legacy")
                .description("Legacy tag")
                .targets(MetaTarget.FEATURE, MetaTarget.SCENARIO)
                .deprecated("Use @Owner instead")
                .build();

        private static final TagType NESTED_ONLY = tagType("NestedOnly")
                .description("Nested-only participant")
                .targets()
                .attribute("id", AttributeType.of(STRING))
                .build();

        private final GherkinLanguage richLanguage = GherkinLanguage.builder()
                .dialects(TestDialects.all())
                .docStringTypes(List.of("json", "sql", "xml"))
                .tagTypes(List.of(
                        OWNER,
                        LOCK,
                        RETRY,
                        AUDIT,
                        SEVERITY,
                        LEGACY,
                        NESTED_ONLY))
                .build();

        private List<Completions.Item> completeAt(String snippetWithCursor) {
            int cursor = snippetWithCursor.indexOf('^');
            String clean = snippetWithCursor.replace("^", "");
            return richLanguage.complete(richLanguage.parse(clean), cursor);
        }

        @Test
        void suggestsTagsFilteredByTargetAndRepeatability() {
            // Feature level excludes SCENARIO-only tags (@Retry, @Audit) and keeps FEATURE tags
            List<Completions.Item> onFeature = completeAt("# extended: true\n@^\nFeature: F\n");
            assertThat(onFeature).extracting(Completions.Item::label)
                    .containsExactlyInAnyOrder("@Owner", "@Lock", "@Severity", "@Legacy");
            Completions.Item owner = onFeature.stream().filter(i -> "@Owner".equals(i.label())).findFirst().orElseThrow();
            assertThat(owner.insertText()).isEqualTo("@Owner(team = \"\")");
            assertThat(owner.kind()).isEqualTo(Completions.Kind.TAG);

            Completions.Item legacy = onFeature.stream().filter(i -> "@Legacy".equals(i.label())).findFirst().orElseThrow();
            assertThat(legacy.deprecated()).isTrue();
            assertThat(legacy.documentation()).contains("Use @Owner instead");

            // Scenario with non-repeatable @Retentar (alias of @Retry) already present omits @Retry
            String withRetry = """
                    # extended: true
                    Feature: F
                      @Retentar(3) @^
                      Scenario: S
                        Given a
                    """;
            assertThat(completeAt(withRetry)).extracting(Completions.Item::label)
                    .doesNotContain("@Retry")
                    .contains("@Owner", "@Lock", "@Audit", "@Severity", "@Legacy");

            // Typing alias prefix suggests the matching alias
            assertThat(completeAt("# extended: true\nFeature: F\n  @Reten^\n  Scenario: S\n    Given x\n"))
                    .extracting(Completions.Item::label)
                    .containsExactly("@Retentar");

            // Nested-only tags (targets = {}) are excluded from top-level completions, and duplicate tag names deduplicate
            GherkinLanguage dupLanguage = GherkinLanguage.builder()
                    .tagTypes(List.of(
                            SEVERITY,
                            new TagType("other.Severity", "Severity", List.of(), "",
                                    List.of(MetaTarget.FEATURE), false, "", List.of()),
                            NESTED_ONLY))
                    .build();
            assertThat(dupLanguage.complete(dupLanguage.parse("# extended: true\n@\nFeature: F\n"), 18))
                    .extracting(Completions.Item::label)
                    .containsExactly("@Severity");
        }

        @Test
        void suggestsAttributesConsideringAliasesAndDirectValues() {
            // Assigning value, which "attempts" aliases, satisfies both value and attempts -> only strict left
            List<Completions.Item> remaining =
                    completeAt("# extended: true\nFeature: F\n  @Retry(attempts = 3, ^)\n  Scenario: S\n");
            assertThat(remaining).extracting(Completions.Item::label, Completions.Item::insertText)
                    .containsExactly(tuple("strict", "strict = false"));

            // @Lock(^) suggests attributes (value: String, mode: Mode)
            assertThat(completeAt("# extended: true\n@Lock(^)\nFeature: F\n"))
                    .extracting(Completions.Item::label)
                    .containsExactlyInAnyOrder("mode", "value");

            // @Severity(^) has value: Level enum -> suggests attribute AND direct enum constants LOW/HIGH
            assertThat(completeAt("# extended: true\n@Severity(^)\nFeature: F\n"))
                    .extracting(Completions.Item::label)
                    .contains("value", "LOW", "HIGH");

            // Value prefix filtering on enum and boolean
            assertThat(completeAt("# extended: true\n@Lock(mode = R^)\nFeature: F\n"))
                    .extracting(Completions.Item::label)
                    .containsExactly("READ");
            assertThat(completeAt("# extended: true\nFeature: F\n  @Retry(strict = f^)\n  Scenario: S\n"))
                    .extracting(Completions.Item::label)
                    .containsExactly("false");
        }

        @Test
        void suggestsObjectLiteralsForNestedTagAttributes() {
            assertThat(completeAt("# extended: true\nFeature: F\n  @Audit(by = ^)\n  Scenario: S\n"))
                    .extracting(Completions.Item::kind, Completions.Item::label, Completions.Item::insertText)
                    .containsExactly(tuple(Completions.Kind.VALUE, "{ ... }", "{ \"\" }"));

            assertThat(completeAt("# extended: true\nFeature: F\n  @Audit(by = @Us^)\n  Scenario: S\n"))
                    .isEmpty();
        }

        @Test
        void suggestsOutlineParametersWithRowPreviews() {
            String outline = """
                    # extended: true
                    Feature: Checkout
                      Scenario Outline: Pay with <me^>
                        Given gateway <currency>

                        Examples:
                          | method | currency |
                          | card   | USD      |
                          | pix    | BRL      |
                    """;
            List<Completions.Item> paramItems = completeAt(replaceOnlyMarker(outline, "<me^>"));
            assertThat(paramItems).extracting(Completions.Item::label, Completions.Item::insertText)
                    .containsExactly(tuple("<method>", "<method>"));
            assertThat(paramItems.get(0).documentation()).contains("card, pix");
            assertThat(paramItems.get(0).kind()).isEqualTo(Completions.Kind.PARAMETER);
        }

        @Test
        void suggestsDirectivesDocStringTypesAndActiveDialectKeywords() {
            assertThat(completeAt("# la^\n")).extracting(Completions.Item::label)
                    .containsExactlyInAnyOrder("# language: en", "# language: es", "# language: pt");
            assertThat(completeAt("# ex^\n")).extracting(Completions.Item::label)
                    .containsExactly("# extended: true");

            assertThat(completeAt("Feature: F\n  Scenario: S\n    Given x\n      \"\"\"js^\n"))
                    .extracting(Completions.Item::label, Completions.Item::kind)
                    .containsExactly(tuple("json", Completions.Kind.DOCSTRING_TYPE));

            List<Completions.Item> ptKeywords = completeAt("# language: pt\n^");
            assertThat(ptKeywords).extracting(Completions.Item::label)
                    .startsWith("Funcionalidade:");

            // Inside scenario after Given -> When and And outrank Feature
            List<Completions.Item> afterGiven = completeAt("Feature: F\n  Scenario: S\n    Given x\n    ^");
            assertThat(afterGiven).extracting(Completions.Item::label)
                    .containsSubsequence("When", "And", "Then", "Scenario:");
        }

        @Test
        void highlightsImplicitObjects() {
            String text = """
                    # extended: true
                    @Owners([{ name = Julia, access = "LIMITED" }])
                    Feature: Access
                    """;
            List<Highlights.Highlight> highlights = LANGUAGE.highlights(LANGUAGE.parse(text));
            List<String> runs = highlights.stream()
                    .map(h -> h.kind() + " " + text.substring(h.offset(), h.end())).toList();
            assertThat(runs).containsSubsequence("TAG @Owners", "TAG_ATTRIBUTE name", "WORD Julia",
                    "TAG_ATTRIBUTE access", "STRING \"LIMITED\"");
        }

        @Test
        void preservesStrictTagsSeverityOnBuilder() {
            GherkinLanguage warnLang = LANGUAGE.toBuilder().strictTags(true, Diagnostic.Severity.WARNING).build();
            assertThat(warnLang.strictTagsSeverity()).isEqualTo(Diagnostic.Severity.WARNING);
            assertThat(warnLang.toBuilder().build().strictTagsSeverity()).isEqualTo(Diagnostic.Severity.WARNING);

            String text = "# extended: true\n@Owner(team = \"core\", extra = 1)\n@Unknown(1)\nFeature: F\n";
            assertThat(warnLang.diagnostics(warnLang.parse(text)))
                    .extracting(Diagnostic::problem, Diagnostic::severity)
                    .containsExactly(
                            tuple(Problem.META_TAG_UNKNOWN_ATTRIBUTE, Diagnostic.Severity.WARNING),
                            tuple(Problem.META_TAG_UNKNOWN, Diagnostic.Severity.WARNING));
        }

        private String replaceOnlyMarker(String template, String targetWithCaret) {
            String cleanTarget = targetWithCaret.replace("^", "");
            int idx = template.indexOf(targetWithCaret);
            String withoutAny = template.replace("^", "");
            int cleanIdx = withoutAny.indexOf(cleanTarget) + targetWithCaret.indexOf('^');
            assertThat(idx).isNotNegative();
            return withoutAny.substring(0, cleanIdx) + "^" + withoutAny.substring(cleanIdx);
        }
    }

    @Nested
    class HoverItems {

        private static final TagType OLD = tagType("Old")
                .description("Legacy marker")
                .deprecated("Use @Modern")
                .build();

        private static final TagType PERSON = tagType("Person")
                .description("Access level")
                .targets()
                .attribute("access", AttributeType.enumOf("Access", List.of("FULL", "LIMITED")), "LIMITED")
                .attribute("name", AttributeType.of(STRING))
                .build();

        private static final TagType OWNERS = tagType("Owners")
                .description("Feature owners")
                .targets(MetaTarget.FEATURE)
                .attribute("value", AttributeType.tagOf("Person", PERSON).arrayOf())
                .build();

        private final GherkinLanguage hoverLanguage = GherkinLanguage.builder()
                .tagTypes(List.of(OWNER, LOCK, OLD))
                .build();

        private Hovers.Hover hoverAt(String source, String target) {
            int offset = source.indexOf(target) + Math.min(1, target.length());
            return hoverLanguage.hover(hoverLanguage.parse(source), offset).orElseThrow();
        }

        @Test
        void supportsCompletionAndHoverInsideImplicitObjects() {
            GherkinLanguage objLang = GherkinLanguage.builder()
                        .tagTypes(List.of(OWNERS))
                    .build();

            String attrDraft = "# extended: true\n@Owners([{ name = Julia,  }])\nFeature: F\n";
            int attrCursor = attrDraft.indexOf(",  }") + 2;
            assertThat(objLang.complete(objLang.parse(attrDraft), attrCursor))
                    .extracting(Completions.Item::label, Completions.Item::insertText)
                    .containsExactly(tuple("access", "access = LIMITED"));

            String valDraft = "# extended: true\n@Owners([{ name = Julia, access =  }])\nFeature: F\n";
            int valCursor = valDraft.indexOf("access =  }") + "access = ".length();
            assertThat(objLang.complete(objLang.parse(valDraft), valCursor))
                    .extracting(Completions.Item::label)
                    .containsExactlyInAnyOrder("FULL", "LIMITED");

            String fullDoc = "# extended: true\n@Owners([{ name = Julia, access = FULL }])\nFeature: Access\n";
            SyntaxTree fullTree = objLang.parse(fullDoc);
            assertThat(objLang.hover(fullTree, fullDoc.indexOf("name") + 1))
                    .get().extracting(Hovers.Hover::kind, Hovers.Hover::title)
                    .containsExactly(Hovers.Kind.ATTRIBUTE, "@Person.name");
            assertThat(objLang.hover(fullTree, fullDoc.indexOf("access") + 1))
                    .get().extracting(Hovers.Hover::kind, Hovers.Hover::title)
                    .containsExactly(Hovers.Kind.ATTRIBUTE, "@Person.access");
            assertThat(objLang.hover(fullTree, fullDoc.indexOf("FULL") + 1))
                    .get().extracting(Hovers.Hover::kind, Hovers.Hover::title)
                    .containsExactly(Hovers.Kind.ATTRIBUTE, "Access.FULL");
        }

        @Test
        void returnsTagAttributeAndOutlineHovers() {
            String source = """
                    # extended: true
                    @Owner(team = "core")
                    @Old
                    Feature: Checkout
                      @Lock(mode = READ)
                      Scenario Outline: Pay by <method>
                        Given endpoint "https://pay.example" for "card"

                        Examples:
                          | method |
                          | card   |
                          | cash   |
                    """;

            Hovers.Hover tagHover = hoverAt(source, "@Owner");
            assertThat(tagHover.kind()).isEqualTo(Hovers.Kind.TAG);
            assertThat(tagHover.title()).isEqualTo("@Owner");
            assertThat(tagHover.signature()).contains("team: String").contains("tier: int = 3");
            assertThat(tagHover.markdown()).contains("@Owner(");

            Hovers.Hover deprecatedHover = hoverAt(source, "@Old");
            assertThat(deprecatedHover.deprecated()).isTrue();
            assertThat(deprecatedHover.deprecatedReason()).isEqualTo("Use @Modern");
            assertThat(deprecatedHover.markdown()).contains("**Deprecated:** Use @Modern");

            Hovers.Hover attrHover = hoverAt(source, "team");
            assertThat(attrHover.kind()).isEqualTo(Hovers.Kind.ATTRIBUTE);
            assertThat(attrHover.title()).isEqualTo("@Owner.team");
            assertThat(attrHover.signature()).isEqualTo("String (required)");

            Hovers.Hover enumHover = hoverAt(source, "READ");
            assertThat(enumHover.kind()).isEqualTo(Hovers.Kind.ATTRIBUTE);
            assertThat(enumHover.title()).isEqualTo("Mode.READ");

            Hovers.Hover paramHover = hoverAt(source, "<method>");
            assertThat(paramHover.kind()).isEqualTo(Hovers.Kind.PARAMETER);
            assertThat(paramHover.title()).isEqualTo("<method>");
            assertThat(paramHover.description()).isEqualTo("Values from Examples: card, cash");

            int headerCellOffset = source.lastIndexOf("method");
            assertThat(hoverLanguage.hover(hoverLanguage.parse(source), headerCellOffset + 1))
                    .get()
                    .extracting(Hovers.Hover::description)
                    .isEqualTo("Values from Examples: card, cash");

            assertThat(hoverLanguage.hover(hoverLanguage.parse(source), source.indexOf("Checkout"))).isEmpty();
        }
    }

    @Nested
    class QuickFixItems {

        private static final TagType FEATURE_ONLY = tagType("FeatureOnly")
                .targets(MetaTarget.FEATURE)
                .build();

        private static final TagType BACKOFF = tagType("Backoff")
                .aliases("Retentar")
                .description("Retry")
                .targets(MetaTarget.SCENARIO)
                .attribute("maxAttempts", AttributeType.of(INT), 2)
                .build();

        private static final TagType INNER_REQ = tagType("InnerReq")
                .attribute("key", AttributeType.of(STRING))
                .build();

        private static final TagType ALL_TYPES = tagType("AllTypes")
                .attribute("b", AttributeType.of(BOOLEAN))
                .attribute("c", AttributeType.of(CHAR))
                .attribute("d", AttributeType.of(DOUBLE))
                .attribute("list", AttributeType.of(STRING).arrayOf())
                .attribute("mode", AttributeType.enumOf("ExecutionMode", List.of("FAST", "SAFE")))
                .attribute("n", AttributeType.of(INT))
                .attribute("nested", AttributeType.tagOf("InnerReq", INNER_REQ))
                .attribute("s", AttributeType.of(STRING))
                .attribute("type", AttributeType.of(CLASS))
                .build();

        private static final TagType POSITIONAL_PLUS = tagType("PositionalPlus")
                .attribute("count", AttributeType.of(INT))
                .attribute("value", AttributeType.of(STRING))
                .build();

        private static final TagType ALIASED_ATTR = tagType("AliasedAttr")
                .attribute("code", AttributeType.of(STRING), "")
                .attribute("label", AttributeType.of(STRING), "", "value")
                .attribute("value", AttributeType.of(STRING), "", "label")
                .build();

        private final GherkinLanguage fixLanguage = GherkinLanguage.builder()
                .strictTags(false)
                .tagTypes(List.of(
                        OWNER,
                        LOCK,
                        TIMEOUT,
                        FEATURE_ONLY,
                        BACKOFF,
                        INNER_REQ,
                        ALL_TYPES,
                        POSITIONAL_PLUS,
                        ALIASED_ATTR))
                .build();

        private QuickFixes.Fix singleFix(GherkinLanguage lang, String text, Problem problem, QuickFixes.Kind kind) {
            SyntaxTree tree = lang.parse(text);
            List<QuickFixes.Fix> matches = lang.quickFixes(tree).stream()
                    .filter(f -> f.diagnostic().problem() == problem && f.kind() == kind)
                    .toList();
            assertThat(matches).hasSize(1);
            return matches.get(0);
        }

        @Test
        void addsAndPromotesExtendedHeaderPreservingBomCrlfAndSecondFeature() {
            String plain = "@Timeout(3) @smoke\nFeature: F\n  Scenario: S\n    Given a\n";
            QuickFixes.Fix plainFix = singleFix(LANGUAGE, plain,
                    Problem.EXTENDED_SYNTAX_WITHOUT_HEADER, QuickFixes.Kind.ADD_EXTENDED_HEADER);
            assertThat(plainFix.preferred()).isTrue();
            assertThat(plainFix.arguments()).isEmpty();
            assertThat(plainFix.title()).isEqualTo("Add '# extended: true' header");
            String fixedPlain = TextEdit.apply(plain, plainFix.edits());
            assertThat(fixedPlain).startsWith("# extended: true\n@Timeout(3)");
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixedPlain))).isEmpty();

            String bomCrlf = "\uFEFF# language: pt\r\n@Timeout(3)\r\nFuncionalidade: F\r\n  Cenário: C\r\n    Dado a\r\n";
            QuickFixes.Fix bomFix = singleFix(LANGUAGE, bomCrlf,
                    Problem.EXTENDED_SYNTAX_WITHOUT_HEADER, QuickFixes.Kind.ADD_EXTENDED_HEADER);
            String fixedBom = TextEdit.apply(bomCrlf, bomFix.edits());
            assertThat(fixedBom).startsWith("\uFEFF# language: pt\r\n# extended: true\r\n@Timeout(3)\r\n");
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixedBom))).isEmpty();

            String multiFeature = """
                    # extended: true
                    @Timeout(1)
                    Feature: One
                      Scenario: A
                        Given a

                    # extended: false
                    @Timeout(2)
                    Feature: Two
                      Scenario: B
                        Given b
                    """;
            QuickFixes.Fix secondFix = singleFix(LANGUAGE, multiFeature,
                    Problem.EXTENDED_SYNTAX_WITHOUT_HEADER, QuickFixes.Kind.ADD_EXTENDED_HEADER);
            String fixedMulti = TextEdit.apply(multiFeature, secondFix.edits());
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixedMulti))).isEmpty();
            assertThat(fixedMulti).doesNotContain("# extended: false");
        }

        @Test
        void separatesAdjacentTags() {
            String text = """
                    # extended: true
                    Feature: F
                      @Lock("a")@Timeout(2)
                      Scenario: S
                        Given a
                    """;
            QuickFixes.Fix fix = singleFix(LANGUAGE, text, Problem.TAGS_NOT_SEPARATED, QuickFixes.Kind.SEPARATE_TAGS);
            assertThat(fix.preferred()).isTrue();
            assertThat(fix.title()).isEqualTo("Insert space between tags");
            String updated = TextEdit.apply(text, fix.edits());
            assertThat(updated).contains("@Lock(\"a\") @Timeout(2)");
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(updated))).isEmpty();
        }

        @Test
        void removesRepeatedAndMisplacedTagsAcrossLineShapes() {
            String aloneOnLine = """
                    # extended: true
                    Feature: F
                      @Lock("a")
                      @Lock("b")
                      Scenario: S
                        Given a
                    """;
            QuickFixes.Fix repFix = singleFix(LANGUAGE, aloneOnLine,
                    Problem.META_TAG_REPEATED, QuickFixes.Kind.REMOVE_TAG);
            assertThat(repFix.preferred()).isFalse();
            assertThat(repFix.arguments()).containsEntry("tag", "Lock");
            assertThat(repFix.title()).isEqualTo("Remove @Lock");
            String fixedAlone = TextEdit.apply(aloneOnLine, repFix.edits());
            assertThat(fixedAlone).isEqualTo("""
                    # extended: true
                    Feature: F
                      @Lock("a")
                      Scenario: S
                        Given a
                    """);
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixedAlone))).isEmpty();

            for (String sample : List.of(
                    "# extended: true\nFeature: F\n  @FeatureOnly @Lock(\"a\")\n  Scenario: S\n    Given a\n",
                    "# extended: true\nFeature: F\n  @Lock(\"a\") @FeatureOnly @Timeout(5)\n  Scenario: S\n    Given a\n",
                    "# extended: true\nFeature: F\n  @Lock(\"a\") @FeatureOnly\n  Scenario: S\n    Given a\n",
                    "# extended: true\nFeature: F\n  @FeatureOnly\n  Scenario: S\n    Given a\n")) {
                QuickFixes.Fix misplacedFix = singleFix(fixLanguage, sample,
                        Problem.META_TAG_NOT_ALLOWED_HERE, QuickFixes.Kind.REMOVE_TAG);
                String fixed = TextEdit.apply(sample, misplacedFix.edits());
                assertThat(fixed).doesNotContain("@FeatureOnly");
                assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixed))).isEmpty();
            }
        }

        @Test
        void addsMissingAttributesForBareEmptyMultilinePositionalAndAllTypes() {
            String bareNoHeader = """
                    @Owner
                    Feature: F
                      Scenario: S
                        Given a
                    """;
            QuickFixes.Fix bareFix = singleFix(fixLanguage, bareNoHeader,
                    Problem.META_TAG_ATTRIBUTE_MISSING, QuickFixes.Kind.ADD_MISSING_ATTRIBUTE);
            assertThat(bareFix.preferred()).isTrue();
            assertThat(bareFix.arguments()).containsEntry("tag", "Owner").containsEntry("attribute", "team");
            assertThat(bareFix.title()).isEqualTo("Add attribute 'team' to @Owner");
            String fixedBare = TextEdit.apply(bareNoHeader, bareFix.edits());
            assertThat(fixedBare).startsWith("# extended: true\n@Owner(team = \"\")");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedBare))).isEmpty();

            String emptyParens = "# extended: true\n@Owner()\nFeature: F\n  Scenario: S\n    Given a\n";
            String fixedEmpty = TextEdit.apply(emptyParens, singleFix(fixLanguage, emptyParens,
                    Problem.META_TAG_ATTRIBUTE_MISSING, QuickFixes.Kind.ADD_MISSING_ATTRIBUTE).edits());
            assertThat(fixedEmpty).contains("@Owner(team = \"\")");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedEmpty))).isEmpty();

            String multiline = """
                    # extended: true
                    @Owner(
                      tier = 1
                    )
                    Feature: F
                      Scenario: S
                        Given a
                    """;
            String fixedMultiline = TextEdit.apply(multiline, singleFix(fixLanguage, multiline,
                    Problem.META_TAG_ATTRIBUTE_MISSING, QuickFixes.Kind.ADD_MISSING_ATTRIBUTE).edits());
            assertThat(fixedMultiline).contains("  tier = 1,\n  team = \"\"\n)");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedMultiline))).isEmpty();

            String positional = "# extended: true\n@PositionalPlus(\"hello\")\nFeature: F\n  Scenario: S\n    Given a\n";
            String fixedPos = TextEdit.apply(positional, singleFix(fixLanguage, positional,
                    Problem.META_TAG_ATTRIBUTE_MISSING, QuickFixes.Kind.ADD_MISSING_ATTRIBUTE).edits());
            assertThat(fixedPos).contains("@PositionalPlus(value = \"hello\", count = 0)");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedPos))).isEmpty();

            // Repeatedly apply ADD_MISSING_ATTRIBUTE across all attribute types until valid
            String allTypes = "# extended: true\n@AllTypes\nFeature: F\n  Scenario: S\n    Given a\n";
            String current = allTypes;
            for (int step = 0; step < 12; step++) {
                SyntaxTree t = fixLanguage.parse(current);
                OptionalFix next = fixLanguage.quickFixes(t).stream()
                        .filter(f -> f.kind() == QuickFixes.Kind.ADD_MISSING_ATTRIBUTE)
                        .findFirst()
                        .map(OptionalFix::new)
                        .orElse(null);
                if (next == null) {
                    break;
                }
                current = TextEdit.apply(current, next.fix().edits());
            }
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(current))).isEmpty();
            assertThat(current).contains("nested = { key = \"\" }");
            assertThat(current).contains("mode = FAST");
        }

        private record OptionalFix(QuickFixes.Fix fix) {}

        @Test
        void renamesAndRemovesUnknownAttributesAndRespectsAliases() {
            String typo = "# extended: true\n@Owner(tem = \"core\")\nFeature: F\n  Scenario: S\n    Given a\n";
            SyntaxTree typoTree = fixLanguage.parse(typo);
            List<QuickFixes.Fix> typoFixes = fixLanguage.quickFixes(typoTree);
            assertThat(typoFixes).extracting(QuickFixes.Fix::kind)
                    .containsExactly(QuickFixes.Kind.RENAME_ATTRIBUTE, QuickFixes.Kind.RENAME_ATTRIBUTE,
                            QuickFixes.Kind.REMOVE_ATTRIBUTE);
            QuickFixes.Fix rename = typoFixes.get(0);
            assertThat(rename.preferred()).isTrue();
            assertThat(rename.arguments()).containsEntry("tag", "Owner").containsEntry("from", "tem")
                    .containsEntry("to", "team");
            assertThat(rename.title()).isEqualTo("Rename attribute 'tem' to 'team'");
            assertThat(typoFixes.get(1).preferred()).isFalse();
            assertThat(typoFixes.get(1).arguments()).containsEntry("to", "tier");
            String fixedTypo = TextEdit.apply(typo, rename.edits());
            assertThat(fixedTypo).contains("@Owner(team = \"core\")");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedTypo))).isEmpty();

            String soleUnknown = "# extended: true\n@Lock(extra = 1)\nFeature: F\n  Scenario: S\n    Given a\n";
            String fixedSole = TextEdit.apply(soleUnknown, singleFix(fixLanguage, soleUnknown,
                    Problem.META_TAG_UNKNOWN_ATTRIBUTE, QuickFixes.Kind.REMOVE_ATTRIBUTE).edits());
            assertThat(fixedSole).contains("@Lock\nFeature: F");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedSole))).isEmpty();

            String multiFirst = """
                    # extended: true
                    @Owner(
                      extra = 1,
                      team = "core"
                    )
                    Feature: F
                      Scenario: S
                        Given a
                    """;
            String fixedMultiFirst = TextEdit.apply(multiFirst, singleFix(fixLanguage, multiFirst,
                    Problem.META_TAG_UNKNOWN_ATTRIBUTE, QuickFixes.Kind.REMOVE_ATTRIBUTE).edits());
            assertThat(fixedMultiFirst).contains("@Owner(\n  team = \"core\"\n)");
            assertThat(fixedMultiFirst).doesNotContain("extra");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedMultiFirst))).isEmpty();

            String multiLast = """
                    # extended: true
                    @Owner(
                      team = "core",
                      extra = 1
                    )
                    Feature: F
                      Scenario: S
                        Given a
                    """;
            String fixedMultiLast = TextEdit.apply(multiLast, singleFix(fixLanguage, multiLast,
                    Problem.META_TAG_UNKNOWN_ATTRIBUTE, QuickFixes.Kind.REMOVE_ATTRIBUTE).edits());
            assertThat(fixedMultiLast).contains("@Owner(\n  team = \"core\"\n)");
            assertThat(fixedMultiLast).doesNotContain("extra");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedMultiLast))).isEmpty();

            String positionalBad = "# extended: true\n@Owner(\"payments\")\nFeature: F\n  Scenario: S\n    Given a\n";
            List<QuickFixes.Fix> posFixes = fixLanguage.quickFixes(fixLanguage.parse(positionalBad));
            assertThat(posFixes).extracting(QuickFixes.Fix::kind)
                    .containsExactly(QuickFixes.Kind.RENAME_ATTRIBUTE, QuickFixes.Kind.REMOVE_ATTRIBUTE);
            String namedPos = TextEdit.apply(positionalBad, posFixes.get(0).edits());
            assertThat(namedPos).contains("@Owner(team = \"payments\")");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(namedPos))).isEmpty();

            // @AliasedAttr already has 'value', so typo 'labl' must NOT suggest 'label' (only 'code' if close)
            String aliased = """
                    # extended: true
                    @AliasedAttr(value = "x", labl = "y")
                    Feature: F
                      Scenario: S
                        Given a
                    """;
            List<QuickFixes.Fix> aliasedFixes = fixLanguage.quickFixes(fixLanguage.parse(aliased));
            assertThat(aliasedFixes).noneMatch(f -> f.kind() == QuickFixes.Kind.RENAME_ATTRIBUTE
                    && "label".equals(f.arguments().get("to")));
        }

        @Test
        void renamesAndRemovesUnknownTagsWithTargetFiltering() {
            String typoTag = """
                    # extended: true
                    Feature: F
                      @Ownr(team = "core")
                      Scenario: S
                        Given a
                    """;
            List<QuickFixes.Fix> fixes = fixLanguage.quickFixes(fixLanguage.parse(typoTag));
            assertThat(fixes).anySatisfy(fix -> {
                assertThat(fix.kind()).isEqualTo(QuickFixes.Kind.RENAME_TAG);
                assertThat(fix.preferred()).isTrue();
                assertThat(fix.arguments()).containsEntry("from", "Ownr").containsEntry("to", "Owner");
                assertThat(fix.title()).isEqualTo("Rename @Ownr to @Owner");
                String renamed = TextEdit.apply(typoTag, fix.edits());
                assertThat(renamed).contains("@Owner(team = \"core\")");
                assertThat(fixLanguage.diagnostics(fixLanguage.parse(renamed))).isEmpty();
            });
            assertThat(fixes).anySatisfy(fix -> {
                assertThat(fix.kind()).isEqualTo(QuickFixes.Kind.REMOVE_TAG);
                String removed = TextEdit.apply(typoTag, fix.edits());
                assertThat(removed).doesNotContain("@Ownr");
                assertThat(fixLanguage.diagnostics(fixLanguage.parse(removed))).isEmpty();
            });

            // Target filtering: FeatureOnly is not suggested on a Scenario
            String scenarioTypo = """
                    # extended: true
                    Feature: F
                      @FeatureOnl
                      Scenario: S
                        Given a
                    """;
            List<QuickFixes.Fix> scenarioFixes = fixLanguage.quickFixes(fixLanguage.parse(scenarioTypo));
            assertThat(scenarioFixes).noneMatch(f -> f.kind() == QuickFixes.Kind.RENAME_TAG
                    && "FeatureOnly".equals(f.arguments().get("to")));

            // Alias matching: Reten -> Retentar or Retry
            String aliasTypo = """
                    # extended: true
                    Feature: F
                      @Retenta
                      Scenario: S
                        Given a
                    """;
            List<QuickFixes.Fix> aliasFixes = fixLanguage.quickFixes(fixLanguage.parse(aliasTypo));
            assertThat(aliasFixes).anySatisfy(fix -> {
                assertThat(fix.kind()).isEqualTo(QuickFixes.Kind.RENAME_TAG);
                assertThat(fix.arguments().get("to")).isEqualTo("Retentar");
                String updated = TextEdit.apply(aliasTypo, fix.edits());
                assertThat(fixLanguage.diagnostics(fixLanguage.parse(updated))).isEmpty();
            });
        }

        @Test
        void addsMissingOutlineColumnsToTablesAndEmptyExamples() {
            String withTable = """
                    Feature: F
                      Scenario Outline: Pay <kind>
                        Given <kind>
                        When paying in <currency>

                        Examples: Cards
                          | kind |
                          | card |
                          | cash |
                    """;
            QuickFixes.Fix fix = singleFix(fixLanguage, withTable,
                    Problem.OUTLINE_UNKNOWN_PARAMETER, QuickFixes.Kind.ADD_OUTLINE_COLUMN);
            assertThat(fix.preferred()).isTrue();
            assertThat(fix.arguments()).containsEntry("column", "currency");
            assertThat(fix.title()).isEqualTo("Add column 'currency' to Examples");
            String updated = TextEdit.apply(withTable, fix.edits());
            assertThat(updated).contains("""
                          | kind | currency |
                          | card |          |
                          | cash |          |
                    """);
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(updated))).isEmpty();

            String twoTables = """
                    Feature: F
                      Scenario Outline: Pay <a>
                        Given <a> and <c>

                        Examples: First
                          | a |
                          | 1 |

                        Examples: Second
                          | a | b |
                          | 3 | 4 |
                    """;
            String updatedTwo = TextEdit.apply(twoTables, singleFix(fixLanguage, twoTables,
                    Problem.OUTLINE_UNKNOWN_PARAMETER, QuickFixes.Kind.ADD_OUTLINE_COLUMN).edits());
            assertThat(updatedTwo).contains("      | a | c |\n      | 1 |   |");
            assertThat(updatedTwo).contains("      | a | b | c |\n      | 3 | 4 |   |");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(updatedTwo))).isEmpty();

            String emptyExamplesNoNewline = "Feature: F\r\n  Scenario Outline: S\r\n    Given <col>\r\n    Examples:";
            String fixedEmpty = TextEdit.apply(emptyExamplesNoNewline, singleFix(fixLanguage, emptyExamplesNoNewline,
                    Problem.OUTLINE_UNKNOWN_PARAMETER, QuickFixes.Kind.ADD_OUTLINE_COLUMN).edits());
            assertThat(fixedEmpty).isEqualTo(
                    "Feature: F\r\n  Scenario Outline: S\r\n    Given <col>\r\n    Examples:\r\n      | col |\r\n");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedEmpty))).isEmpty();

            String pipeName = "Feature: F\n  Scenario Outline: S\n    Given <a|b>\n    Examples:\n      | x |\n";
            String fixedPipe = TextEdit.apply(pipeName, singleFix(fixLanguage, pipeName,
                    Problem.OUTLINE_UNKNOWN_PARAMETER, QuickFixes.Kind.ADD_OUTLINE_COLUMN).edits());
            assertThat(fixedPipe).contains("| x | a\\|b |");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(fixedPipe))).isEmpty();
        }

        @Test
        void addsExamplesWithAColumnForEachParameterOfAnOutlineWithoutThem() {
            String outline = """
                    Feature: F
                      Scenario Outline: Pay <kind>
                        Given a <kind> card
                        When paying <amount> in <currency>
                          \"\"\"
                          receipt for <amount>
                          \"\"\"
                        Then it is <kind>

                      Scenario: Next
                        Given a card
                    """;
            QuickFixes.Fix fix = singleFix(fixLanguage, outline,
                    Problem.OUTLINE_WITHOUT_EXAMPLES, QuickFixes.Kind.ADD_EXAMPLES);
            assertThat(fix.preferred()).isTrue();
            assertThat(fix.title()).isEqualTo("Add Examples with kind, amount, currency");
            String updated = TextEdit.apply(outline, fix.edits());
            assertThat(updated).contains("""
                        Then it is <kind>

                        Examples:
                          | kind | amount | currency |
                          |      |        |          |

                      Scenario: Next
                    """);
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(updated))).isEmpty();
        }

        @Test
        void addsExamplesInTheFeaturesLanguageUnderARule() {
            String outline = """
                    # language: es
                    Característica: F
                      Regla: R
                        Esquema del escenario: S
                          Dado <a|b> y <c>
                    """.replace("\n", "\r\n");
            String updated = TextEdit.apply(outline, singleFix(LANGUAGE, outline,
                    Problem.OUTLINE_WITHOUT_EXAMPLES, QuickFixes.Kind.ADD_EXAMPLES).edits());
            assertThat(updated).isEqualTo("""
                    # language: es
                    Característica: F
                      Regla: R
                        Esquema del escenario: S
                          Dado <a|b> y <c>

                          Ejemplos:
                            | a\\|b | c |
                            |      |   |
                    """.replace("\n", "\r\n"));
            assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(updated))).isEmpty();
        }

        @Test
        void makesAnOutlineNamingNoParameterAPlainScenario() {
            String outline = "Feature: F\n  Scenario Outline: Pay\n    Given a card\n";
            QuickFixes.Fix fix = singleFix(fixLanguage, outline,
                    Problem.OUTLINE_WITHOUT_EXAMPLES, QuickFixes.Kind.CHANGE_TO_SCENARIO);
            assertThat(fix.title()).isEqualTo("Change to 'Scenario'");
            assertThat(fixLanguage.quickFixes(fixLanguage.parse(outline))).extracting(QuickFixes.Fix::kind)
                    .as("no table to add, with no column for it")
                    .containsExactly(QuickFixes.Kind.CHANGE_TO_SCENARIO);
            String updated = TextEdit.apply(outline, fix.edits());
            assertThat(updated).isEqualTo("Feature: F\n  Scenario: Pay\n    Given a card\n");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(updated))).isEmpty();

            String spanish = "# language: es\nCaracterística: F\n  Esquema del escenario: Pagar\n    Dado una tarjeta\n";
            assertThat(TextEdit.apply(spanish, singleFix(LANGUAGE, spanish,
                    Problem.OUTLINE_WITHOUT_EXAMPLES, QuickFixes.Kind.CHANGE_TO_SCENARIO).edits()))
                    .isEqualTo("# language: es\nCaracterística: F\n  Escenario: Pagar\n    Dado una tarjeta\n");
        }

        @Test
        void fillsAShortRowWithEmptyCellsAsWideAsItsColumns() {
            String table = """
                    Feature: F
                      Scenario: S
                        Given the prices
                          | item | price | currency |
                          | book |
                          | pen  | 2     | EUR      |
                    """;
            QuickFixes.Fix fix = singleFix(fixLanguage, table, Problem.ROW_WIDTH, QuickFixes.Kind.ADD_ROW_CELLS);
            assertThat(fix.preferred()).isTrue();
            assertThat(fix.title()).isEqualTo("Add 2 empty cells");
            String updated = TextEdit.apply(table, fix.edits());
            assertThat(updated).contains("""
                          | item | price | currency |
                          | book |       |          |
                          | pen  | 2     | EUR      |
                    """);
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(updated))).isEmpty();
        }

        @Test
        void removesTheCellsOfALongRowNamingThoseThatHoldAValue() {
            String blank = "Feature: F\n  Scenario: S\n    Given n\n      | a |\n      | 1 |   |\n";
            QuickFixes.Fix emptyCell = singleFix(fixLanguage, blank, Problem.ROW_WIDTH,
                    QuickFixes.Kind.REMOVE_ROW_CELLS);
            assertThat(emptyCell.title()).isEqualTo("Remove 1 empty cell");
            assertThat(emptyCell.preferred()).as("no value is lost").isTrue();
            assertThat(TextEdit.apply(blank, emptyCell.edits()))
                    .isEqualTo("Feature: F\n  Scenario: S\n    Given n\n      | a |\n      | 1 |\n");

            String valued = "Feature: F\n  Scenario: S\n    Given n\n      | a |\n      | 1 | 2 | x\\|y |\n";
            QuickFixes.Fix withValues = singleFix(fixLanguage, valued, Problem.ROW_WIDTH,
                    QuickFixes.Kind.REMOVE_ROW_CELLS);
            assertThat(withValues.title()).isEqualTo("Remove cells '2', 'x|y'");
            assertThat(withValues.preferred()).as("values would be lost").isFalse();
            String updated = TextEdit.apply(valued, withValues.edits());
            assertThat(updated).isEqualTo("Feature: F\n  Scenario: S\n    Given n\n      | a |\n      | 1 |\n");
            assertThat(fixLanguage.diagnostics(fixLanguage.parse(updated))).isEmpty();
        }

        @Test
        void isolatesForDiagnosticCachesPerTreeAndIgnoresOutOfBoundsDiagnostics() {
            String text = "@Timeout(3)\nFeature: F\n  Scenario Outline: S\n    Given <x>\n    Examples:\n      | y |\n";
            SyntaxTree tree = LANGUAGE.parse(text);
            List<Diagnostic> diagnostics = LANGUAGE.diagnostics(tree);
            assertThat(diagnostics).hasSize(2);
            assertThat(LANGUAGE.quickFixes(tree, diagnostics.get(1)))
                    .extracting(QuickFixes.Fix::kind)
                    .containsExactly(QuickFixes.Kind.ADD_OUTLINE_COLUMN);
            assertThat(LANGUAGE.quickFixes(tree)).isSameAs(LANGUAGE.quickFixes(tree));
            Diagnostic outOfBounds = Diagnostic.of(Problem.OUTLINE_UNKNOWN_PARAMETER, text.length() + 5,
                    text.length() + 10, "name", "z");
            assertThat(LANGUAGE.quickFixes(tree, outOfBounds)).isEmpty();
        }
    }

    @Nested
    class StepGlueSupport {

        private final GherkinLanguage stepLanguage = GherkinLanguage.builder()
                .parameterType(new ParameterTypeSchema("$color", List.of("red", "green|blue"), 0, "", "Color",
                        "Palette color"))
                .stepTypes(List.of(
                        new StepType("s.cukes", StepType.Kind.GIVEN,
                                "I have {int} $color cucumbers in my belly",
                                StepType.PatternKind.EXPRESSION,
                                List.of(
                                        StepType.Parameter.of("count", "int"),
                                        StepType.Parameter.of("color", "Color")),
                                StepType.Argument.NONE, "Seeds inventory", ""),
                        StepType.of("s.gateway", StepType.Kind.GIVEN, "the gateway is {string}",
                                List.of(StepType.Parameter.of("url", "String")),
                                StepType.Argument.NONE, "Configures payment gateway"),
                        StepType.of("s.cart.table", StepType.Kind.GIVEN, "items in cart",
                                List.of(), StepType.Argument.DATA_TABLE, "Cart table items"),
                        StepType.of("s.cart.plain", StepType.Kind.GIVEN, "items in cart",
                                List.of(), StepType.Argument.NONE, "Empty cart"),
                        new StepType("s.pay.regex", StepType.Kind.WHEN, "^I pay (\\d+(?:\\.\\d+)?) in (\\w+)$",
                                StepType.PatternKind.REGEX,
                                List.of(
                                        StepType.Parameter.of("amount", "BigDecimal"),
                                        StepType.Parameter.of("currency", "String")),
                                StepType.Argument.DOC_STRING, "Executes payment", ""),
                        new StepType("s.old", StepType.Kind.THEN, "the receipt matches {word}",
                                StepType.PatternKind.EXPRESSION,
                                List.of(StepType.Parameter.of("code", "String")),
                                StepType.Argument.NONE, "Verifies receipt", "Use 'receipt equals'"),
                        StepType.of("s.any", StepType.Kind.ANY, "audit log is flushed"),
                        StepType.of("s.dup1", StepType.Kind.THEN, "duplicate outcome"),
                        StepType.of("s.dup2", StepType.Kind.ANY, "duplicate outcome")))
                .build();

        @Test
        void validatesMatchesDisambiguatesAndReportsGlueDiagnostics() {
            String source = """
                    Feature: Checkout
                      Background:
                        Given the gateway is "https://pay.example"
                        And items in cart
                          | sku |
                          | A   |

                      Scenario Outline: Eat <n> cukes
                        Given I have <n> green cucumbers in my belly
                        And I have 2 red cucumbers in my belly
                        When I pay 19.50 in USD
                          | unexpected |
                        Then the receipt matches OK
                        And duplicate outcome
                        * missing step definition
                        * audit log is flushed

                        Examples:
                          | n |
                          | 3 |
                    """;

            SyntaxTree tree = stepLanguage.parse(source);
            List<Diagnostic> diagnostics = stepLanguage.diagnostics(tree);
            assertThat(diagnostics)
                    .extracting(Diagnostic::problem, d -> source.substring(d.offset(), d.end()))
                    .containsExactly(
                            tuple(Problem.STEP_ARGUMENT_MISMATCH, "| unexpected |"),
                            tuple(Problem.STEP_DEPRECATED, "the receipt matches OK"),
                            tuple(Problem.STEP_AMBIGUOUS, "duplicate outcome"),
                            tuple(Problem.STEP_UNIMPLEMENTED, "missing step definition"));

            Diagnostic mismatch = diagnostics.get(0);
            assertThat(mismatch.problem().group()).isEqualTo(Problem.Group.STEP);
            assertThat(mismatch.severity()).isEqualTo(Diagnostic.Severity.ERROR);
            assertThat(mismatch.arguments())
                    .containsEntry("expected", "docString")
                    .containsEntry("found", "table");

            Diagnostic missingDoc = stepLanguage.diagnostics(stepLanguage.parse(
                    "Feature: F\n  Scenario: S\n    When I pay 10 in EUR\n")).get(0);
            assertThat(missingDoc.problem()).isEqualTo(Problem.STEP_ARGUMENT_MISMATCH);
            assertThat(missingDoc.arguments()).containsEntry("expected", "docString").containsEntry("found", "none");
        }

        @Test
        void aStepMatchingOnlyADefinitionForAnotherKeywordWarnsAndMatchesIt() {
            String source = """
                    Feature: F
                      Scenario: S
                        Given I pay 3 in EUR
                          ```
                          x
                          ```
                        When the gateway is "https://x"
                        And the gateway is "https://y"
                    """;
            SyntaxTree tree = stepLanguage.parse(source);

            assertThat(stepLanguage.diagnostics(tree))
                    .extracting(Diagnostic::problem, Diagnostic::severity, d -> source.substring(d.offset(), d.end()),
                            Diagnostic::message)
                    .containsExactly(
                            tuple(Problem.STEP_KEYWORD_MISMATCH, Diagnostic.Severity.WARNING, "I pay 3 in EUR",
                                    "Step '^I pay (\\d+(?:\\.\\d+)?) in (\\w+)$' is for When steps, but is used as a"
                                            + " Given step"),
                            tuple(Problem.STEP_KEYWORD_MISMATCH, Diagnostic.Severity.WARNING,
                                    "the gateway is \"https://x\"",
                                    "Step 'the gateway is {string}' is for Given steps, but is used as a When step"),
                            tuple(Problem.STEP_KEYWORD_MISMATCH, Diagnostic.Severity.WARNING,
                                    "the gateway is \"https://y\"",
                                    "Step 'the gateway is {string}' is for Given steps, but is used as a When step"));
            assertThat(stepLanguage.matchedStepAt(tree, source.indexOf("gateway")))
                    .as("the step runs with the definition, so it navigates and hovers as matched")
                    .map(match -> match.stepType().id())
                    .contains("s.gateway");
        }

        @Test
        void aStepPrefersTheDefinitionForItsKeyword() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("given", StepType.Kind.GIVEN, "the cart is empty"),
                    StepType.of("then", StepType.Kind.THEN, "the cart is empty"))).build();
            String source = "Feature: F\n  Scenario: S\n    Then the cart is empty\n    When the cart is empty\n";
            SyntaxTree tree = language.parse(source);

            assertThat(language.matchedStepAt(tree, source.indexOf("Then") + 6))
                    .map(match -> match.stepType().id()).contains("then");
            assertThat(language.diagnostics(tree))
                    .as("under a keyword neither is for, both match")
                    .extracting(Diagnostic::problem)
                    .containsExactly(Problem.STEP_AMBIGUOUS);
        }

        @Test
        void anOutlineStepMatchingOnlyUnderAnotherKeywordWarns() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.regex("coins", StepType.Kind.GIVEN, "^I have (\\d+) coins$"))).build();
            String source = """
                    Feature: F
                      Scenario Outline: S
                        Then I have <count> coins

                        Examples:
                          | count |
                          | 3     |
                    """;

            assertThat(language.diagnostics(language.parse(source)))
                    .extracting(Diagnostic::problem, d -> d.arguments().get("kind"), d -> d.arguments().get("keyword"))
                    .containsExactly(tuple(Problem.STEP_KEYWORD_MISMATCH, "given", "then"));
        }

        private final GherkinLanguage skuLanguage = GherkinLanguage.builder()
                .parameterType(new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "Sku",
                        "a stock keeping unit"))
                .stepTypes(List.of(StepType.of("add", StepType.Kind.WHEN, "I add {int} of {sku} to the cart")))
                .build();

        @Test
        void anEnumValueItsTypeLacksIsReplacedWithItsConstantsTheLikeliestPreferred() {
            GherkinLanguage language = GherkinLanguage.builder().tagTypes(List.of(new TagType("retry.Retry", "Retry",
                    List.of(), "", List.of(MetaTarget.SCENARIO), false, "",
                    List.of(TagAttribute.of("mode", AttributeType.enumOf("Mode", List.of("FAST", "FULL", "NEVER")),
                            "FAST"))))).build();
            String source = """
                    # extended: true
                    Feature: F
                      @Retry(mode = FASR)
                      Scenario: S
                      @Retry(mode = "nevr")
                      Scenario: T
                      @Retry(mode = ZZZZZZ)
                      Scenario: U
                    """;
            SyntaxTree tree = language.parse(source);
            List<Diagnostic> invalid = language.diagnostics(tree).stream()
                    .filter(diagnostic -> diagnostic.problem() == Problem.META_TAG_ATTRIBUTE_INVALID).toList();
            assertThat(invalid).hasSize(3);

            List<QuickFixes.Fix> fasr = language.quickFixes(tree, invalid.get(0));
            assertThat(fasr).extracting(QuickFixes.Fix::title, QuickFixes.Fix::preferred).containsExactly(
                    tuple("Replace mode 'FASR' with FAST", true), tuple("Replace mode 'FASR' with FULL", false),
                    tuple("Replace mode 'FASR' with NEVER", false));
            assertThat(TextEdit.apply(source, fasr.getFirst().edits())).contains("@Retry(mode = FAST)");
            // a quoted value keeps its quotes
            List<QuickFixes.Fix> nevr = language.quickFixes(tree, invalid.get(1));
            assertThat(nevr.getFirst().arguments()).containsEntry("to", "NEVER");
            assertThat(TextEdit.apply(source, nevr.getFirst().edits())).contains("@Retry(mode = \"NEVER\")");
            // a value like none is offered every constant, none preferred
            assertThat(language.quickFixes(tree, invalid.get(2))).extracting(QuickFixes.Fix::preferred)
                    .containsExactly(false, false, false);
        }

        @Test
        void aValueItsParameterTypeRejectsIsToldOfInsteadOfAnUnimplementedStep() {
            String source = "Feature: F\n  Scenario: S\n    When I add 2 of ab-12 to the cart\n";
            SyntaxTree tree = skuLanguage.parse(source);

            List<Diagnostic> diagnostics = skuLanguage.diagnostics(tree);
            assertThat(diagnostics)
                    .extracting(Diagnostic::problem, Diagnostic::severity, d -> source.substring(d.offset(), d.end()),
                            Diagnostic::message)
                    .containsExactly(tuple(Problem.STEP_ARGUMENT_INVALID, Diagnostic.Severity.WARNING, "ab-12",
                            "'ab-12' is not a {sku} (a stock keeping unit): expected text matching [A-Z]{3}-\\d{4},"
                                    + " such as AAA-1111"));

            assertThat(skuLanguage.quickFixes(tree, diagnostics.get(0)))
                    .singleElement()
                    .satisfies(fix -> {
                        assertThat(fix.kind()).isEqualTo(QuickFixes.Kind.REPLACE_STEP_VALUE);
                        assertThat(fix.title()).isEqualTo("Replace 'ab-12' with a sample {sku}: AAA-1111");
                        assertThat(TextEdit.apply(source, fix.edits()))
                                .contains("When I add 2 of AAA-1111 to the cart");
                    });
        }

        @Test
        void anOutlineRowsValueItsParameterTypeRejectsIsToldOfAtTheStep() {
            String source = """
                    Feature: F
                      Scenario Outline: S
                        When I add 2 of <sku> to the cart

                        Examples:
                          | sku      |
                          | ABC-1234 |
                          | nope     |
                    """;
            SyntaxTree tree = skuLanguage.parse(source);

            List<Diagnostic> diagnostics = skuLanguage.diagnostics(tree);
            assertThat(diagnostics)
                    .extracting(Diagnostic::problem, d -> d.arguments().get("value"),
                            d -> source.substring(d.offset(), d.end()))
                    .containsExactly(tuple(Problem.STEP_ARGUMENT_INVALID, "nope", "I add 2 of <sku> to the cart"));
            assertThat(skuLanguage.quickFixes(tree, diagnostics.get(0))).as("the row is fixed, not the step").isEmpty();
        }

        @Test
        void anOutlineRowAnotherDefinitionMatchesIsNoRejectedValue() {
            GherkinLanguage language = skuLanguage.toBuilder()
                    .stepTypes(List.of(
                            StepType.of("add", StepType.Kind.WHEN, "I add {int} of {sku} to the cart"),
                            StepType.of("gift", StepType.Kind.WHEN, "I add {int} of gift cards to the cart")))
                    .build();
            String source = """
                    Feature: F
                      Scenario Outline: S
                        When I add 2 of <sku> to the cart

                        Examples:
                          | sku        |
                          | ABC-1234   |
                          | gift cards |
                    """;

            assertThat(language.diagnostics(language.parse(source))).isEmpty();
        }

        @Test
        void aNearMissWhoseWhereLeavesOutTheScenarioIsNone() {
            GherkinLanguage language = skuLanguage.toBuilder()
                    .stepTypes(List.of(StepType.of("add", StepType.Kind.WHEN, "I add {int} of {sku} to the cart")
                            .withWhere("@web")))
                    .build();
            String source = "Feature: F\n  Scenario: S\n    When I add 2 of ab-12 to the cart\n";

            assertThat(language.diagnostics(language.parse(source))).extracting(Diagnostic::problem)
                    .containsExactly(Problem.STEP_UNIMPLEMENTED);
        }

        @Test
        void aNarrowedDefinitionSpecializesOneThatAppliesEverywhere() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("browser", StepType.Kind.WHEN, "the shopper pays").withWhere("@web"),
                    StepType.of("anyway", StepType.Kind.WHEN, "the shopper pays"))).build();
            String source = """
                    Feature: F
                      @web
                      Scenario: In the browser
                        When the shopper pays
                      Scenario: Elsewhere
                        When the shopper pays
                    """;
            SyntaxTree tree = language.parse(source);

            assertThat(language.diagnostics(tree)).isEmpty();
            assertThat(language.matchedStepAt(tree, source.indexOf("shopper") + 1))
                    .map(match -> match.stepType().id()).contains("browser");
            assertThat(language.matchedStepAt(tree, source.lastIndexOf("shopper") + 1))
                    .map(match -> match.stepType().id()).contains("anyway");
        }

        @Test
        void twoNarrowedDefinitionsThatBothApplyAreAmbiguous() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("browser", StepType.Kind.WHEN, "the shopper pays").withWhere("@web"),
                    StepType.of("desktop", StepType.Kind.WHEN, "the shopper pays").withWhere("not @mobile"),
                    StepType.of("anyway", StepType.Kind.WHEN, "the shopper pays"))).build();
            String source = "Feature: F\n  @web\n  Scenario: S\n    When the shopper pays\n";

            assertThat(language.diagnostics(language.parse(source)))
                    .extracting(Diagnostic::problem, d -> d.list("definitions"), d -> d.list("patterns"))
                    .containsExactly(tuple(Problem.STEP_AMBIGUOUS, List.of("browser", "desktop"),
                            List.of("the shopper pays", "the shopper pays")));
        }

        @Test
        void aBackgroundStepIsSpecializedForEachScenarioItRunsIn() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("browser", StepType.Kind.GIVEN, "a shop").withWhere("@web"),
                    StepType.of("anyway", StepType.Kind.GIVEN, "a shop"))).build();
            String source = """
                    Feature: F
                      Background:
                        Given a shop
                      @web
                      Scenario: In the browser
                      Scenario: Elsewhere
                    """;

            assertThat(language.diagnostics(language.parse(source))).extracting(Diagnostic::problem)
                    .doesNotContain(Problem.STEP_AMBIGUOUS);
        }

        @Test
        void eachExamplesOfAnOutlineIsSpecializedOnItsOwn() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("web", StepType.Kind.WHEN, "the shopper pays").withWhere("@web"),
                    StepType.of("mobile", StepType.Kind.WHEN, "the shopper pays").withWhere("@mobile"))).build();
            String source = """
                    Feature: F
                      Scenario Outline: S
                        When the shopper pays

                        @web
                        Examples:
                          | n |
                          | 1 |

                        @mobile
                        Examples:
                          | n |
                          | 2 |
                    """;

            assertThat(language.diagnostics(language.parse(source))).isEmpty();
        }

        @Test
        void hoveringAStepsValueShowsWhatItsParameterTypeAccepts() {
            String source = "Feature: F\n  Scenario: S\n    When I add 2 of ABC-1234 to the cart\n";
            SyntaxTree tree = skuLanguage.parse(source);

            Hovers.Hover hover = skuLanguage.hover(tree, source.indexOf("ABC") + 1).orElseThrow();
            assertThat(hover.kind()).isEqualTo(Hovers.Kind.PARAMETER);
            assertThat(hover.signature()).isEqualTo("{sku}: {sku}");
            assertThat(hover.description())
                    .isEqualTo("a stock keeping unit\n\nMatches [A-Z]{3}-\\d{4}, such as AAA-1111"
                            + "\n\nIn step WHEN: I add {int} of {sku} to the cart\n\nParameters: {int}: int = 2, {sku}: Sku"
                            + " = ABC-1234");
            assertThat(source.substring(hover.offset(), hover.end())).isEqualTo("ABC-1234");
            assertThat(skuLanguage.hover(tree, source.indexOf("cart")).orElseThrow().kind())
                    .as("elsewhere on the step, the step's hover").isEqualTo(Hovers.Kind.STEP);
        }

        @Test
        void completionFillsInASampleItsParameterTypeAccepts() {
            String source = "Feature: F\n  Scenario: S\n    When I add";
            assertThat(skuLanguage.complete(skuLanguage.parse(source), source.length()))
                    .extracting(Completions.Item::insertText)
                    .containsExactly("I add 1 of AAA-1111 to the cart");
        }

        @Test
        void aParameterTypesExampleIsWhatCompletionMessagesAndFixesUse() {
            GherkinLanguage language = GherkinLanguage.builder()
                    .parameterType(new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "Sku", "",
                            "TEA-0042"))
                    .stepTypes(List.of(StepType.of("add", StepType.Kind.WHEN, "I add {sku} to the cart")))
                    .build();
            String draft = "Feature: F\n  Scenario: S\n    When I add";
            assertThat(language.complete(language.parse(draft), draft.length()))
                    .extracting(Completions.Item::insertText)
                    .containsExactly("I add TEA-0042 to the cart");

            String source = "Feature: F\n  Scenario: S\n    When I add tea to the cart\n";
            SyntaxTree tree = language.parse(source);
            Diagnostic invalid = language.diagnostics(tree).get(0);
            assertThat(invalid.message())
                    .isEqualTo("'tea' is not a {sku}: expected text matching [A-Z]{3}-\\d{4}, such as TEA-0042");
            assertThat(language.quickFixes(tree, invalid)).extracting(QuickFixes.Fix::title)
                    .containsExactly("Replace 'tea' with a sample {sku}: TEA-0042");
        }

        @Test
        void completesStepsForOtherKeywordsAfterThoseForTheStepsKeyword() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("then", StepType.Kind.THEN, "the cart holds {int} items"),
                    StepType.of("any", StepType.Kind.ANY, "the cart is shown"),
                    StepType.of("given", StepType.Kind.GIVEN, "the cart is empty"))).build();
            String source = "Feature: F\n  Scenario: S\n    Given the cart";
            SyntaxTree tree = language.parse(source);

            assertThat(language.complete(tree, source.length()))
                    .extracting(Completions.Item::label, Completions.Item::detail)
                    .containsExactly(
                            tuple("the cart is shown", "ANY"),
                            tuple("the cart is empty", "GIVEN"),
                            tuple("the cart holds {int} items", "THEN"));
        }

        @Test
        void highlightsMatchedStepArgumentsBehindParameters() {
            String source = """
                    Feature: Highlights
                      Scenario Outline: Cukes
                        Given I have <n> blue cucumbers in my belly
                        And the gateway is "https://pay.example"
                        When I pay 42.50 in BRL
                          ```json
                          {}
                          ```

                        Examples:
                          | n |
                          | 5 |
                    """;
            SyntaxTree tree = stepLanguage.parse(source);
            List<Highlights.Highlight> highlights = stepLanguage.highlights(tree);
            assertThat(highlights)
                    .filteredOn(h -> h.kind() == Highlights.Kind.STEP_ARGUMENT)
                    .extracting(h -> source.substring(h.offset(), h.end()))
                    .containsExactly("blue", "\"https://pay.example\"", "42.50", "BRL");
            assertThat(highlights)
                    .filteredOn(h -> h.kind() == Highlights.Kind.OUTLINE_PARAMETER)
                    .extracting(h -> source.substring(h.offset(), h.end()))
                    .containsExactly("<n>");
        }

        @Test
        void completesAndHoversStepsRespectingEffectiveKeywordsAndInnerTokens() {
            String draft = """
                    Feature: Completion
                      Scenario: Flow
                        Given the gateway is "https://x"
                        And items
                        When pay
                        Then rec
                    """;
            SyntaxTree draftTree = stepLanguage.parse(draft);

            // After "Given " (trailing space, empty prefix) -> still inside GIVEN step
            String trailingSpace = "Feature: F\n  Scenario: S\n    Given ";
            SyntaxTree trailingTree = stepLanguage.parse(trailingSpace);
            assertThat(stepLanguage.complete(trailingTree, trailingSpace.length()))
                    .extracting(Completions.Item::kind, Completions.Item::label)
                    .contains(tuple(Completions.Kind.STEP, "items in cart"));

            // After "Given ... And items" -> inherits GIVEN
            List<Completions.Item> andItems = stepLanguage.complete(draftTree, draft.indexOf("And items") + 9);
            assertThat(andItems)
                    .extracting(Completions.Item::kind, Completions.Item::label)
                    .contains(tuple(Completions.Kind.STEP, "items in cart"))
                    .noneMatch(t -> t.toList().get(1).equals("^I pay (\\d+(?:\\.\\d+)?) in (\\w+)$"));

            // After "When pay" -> WHEN only
            List<Completions.Item> whenItems = stepLanguage.complete(draftTree, draft.indexOf("When pay") + 8);
            assertThat(whenItems)
                    .extracting(Completions.Item::label, Completions.Item::detail)
                    .containsExactly(tuple("^I pay (\\d+(?:\\.\\d+)?) in (\\w+)$", "WHEN [DocString]"));
            // the regex reads as text with a sample per group, and the DocString it expects is opened after it
            Completions.Item pay = whenItems.get(0);
            assertThat(pay.insertText()).isEqualTo("I pay 1 in currency\n      \"\"\"\n      \n      \"\"\"");
            assertThat(pay.tabStops())
                    .extracting(stop -> pay.insertText().substring(stop.offset(), stop.end()), Completions.TabStop::name)
                    .containsExactly(tuple("1", "amount"), tuple("currency", "currency"), tuple("", "content"));

            // After "Then rec" -> marks deprecated step
            List<Completions.Item> thenItems = stepLanguage.complete(draftTree, draft.indexOf("Then rec") + 8);
            assertThat(thenItems).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(Completions.Kind.STEP);
                assertThat(item.deprecated()).isTrue();
                assertThat(item.documentation()).isEqualTo("Verifies receipt");
            });

            // Hover over matched step text
            String hoverSrc = """
                    Feature: Hover
                      Scenario: S
                        Given the gateway is "https://pay.example"
                        When I pay 12 in USD
                          ```txt
                          ok
                          ```
                    """;
            SyntaxTree hoverTree = stepLanguage.parse(hoverSrc);
            Hovers.Hover stepHover = stepLanguage.hover(hoverTree, hoverSrc.indexOf("gateway is")).orElseThrow();
            assertThat(stepHover.kind()).isEqualTo(Hovers.Kind.STEP);
            assertThat(stepHover.title()).isEqualTo("the gateway is {string}");
            assertThat(stepHover.signature()).isEqualTo("GIVEN: the gateway is {string}");
            assertThat(stepHover.description()).contains("Configures payment gateway")
                    .as("a string's value is the text inside its quotes").contains("url: String = https://pay.example");

            Hovers.Hover regexHover = stepLanguage.hover(hoverTree, hoverSrc.indexOf("pay 12")).orElseThrow();
            assertThat(regexHover.kind()).isEqualTo(Hovers.Kind.STEP);
            assertThat(regexHover.signature()).isEqualTo("WHEN: ^I pay (\\d+(?:\\.\\d+)?) in (\\w+)$ [DocString]");
            assertThat(regexHover.description()).contains("amount: BigDecimal = 12, currency: String = USD");

            GherkinLanguage coins = GherkinLanguage.builder()
                    .stepTypes(List.of(StepType.regex("coins", StepType.Kind.ANY, "^I have (\\d+) coin(s)?$"))).build();
            String coinSrc = "Feature: F\n  Scenario: S\n    Given I have 1 coin\n";
            assertThat(coins.hover(coins.parse(coinSrc), coinSrc.indexOf("have")).orElseThrow().description())
                    .isEqualTo("Parameters: arg0 = 1, arg1 (not given)");
        }

        @Test
        void outlinePlaceholdersMatchOnlyInOutlines() {
            String source = """
                    Feature: F
                      Scenario: Plain
                        Given the gateway is <url>

                      Scenario: With examples
                        Given the gateway is <url>

                        Examples:
                          | url |
                          | "x" |
                    """;

            assertThat(stepLanguage.diagnostics(stepLanguage.parse(source)))
                    .extracting(Diagnostic::problem, d -> d.offset() < source.indexOf("With examples"))
                    .containsExactly(tuple(Problem.STEP_UNIMPLEMENTED, true));
        }

        @Test
        void anOutlineStepMatchesAsItsExamplesFillItIn() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.regex("coins", StepType.Kind.ANY, "^I have (\\d+) coins$"),
                    StepType.of("pay", StepType.Kind.ANY, "I pay {int}"))).build();
            String source = """
                    Feature: F
                      Scenario Outline: S
                        Given I have <count> coins
                        When I pay <count>
                        Then I have <left> coins

                        Examples:
                          | count | left |
                          | 3     | 1    |

                        Examples:
                          | count | left |
                          | 4     | none |
                    """;

            assertThat(language.diagnostics(language.parse(source)))
                    .extracting(Diagnostic::problem, d -> d.arguments().get("text"),
                            d -> source.substring(d.offset(), d.end()))
                    .as("each row's step matches the regular expression, but the last row's 'none'")
                    .containsExactly(tuple(Problem.STEP_UNIMPLEMENTED, "I have none coins", "I have <left> coins"));
            String noRows = "Feature: F\n  Scenario Outline: S\n    Given I have <count> coins\n";
            assertThat(language.diagnostics(language.parse(noRows)))
                    .extracting(Diagnostic::problem, d -> d.arguments().get("text"))
                    .as("with no rows to fill it in, the outline warns of missing Examples and the step is unmatched")
                    .containsExactly(
                            tuple(Problem.OUTLINE_WITHOUT_EXAMPLES, null),
                            tuple(Problem.STEP_UNIMPLEMENTED, "I have <count> coins"));
        }

        @Test
        void listsTheStepDefinitionsThatCannotCompile() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    StepType.of("ok", StepType.Kind.ANY, "I pay {int}"),
                    StepType.of("typo", StepType.Kind.ANY, "I pay {itn}"))).build();

            assertThat(language.invalidSteps()).extracting(invalid -> invalid.stepType().id(),
                    StepMatcher.InvalidStep::reason).containsExactly(
                    tuple("typo", "Unknown parameter type '{itn}' in step expression 'I pay {itn}'"));
        }

        @Test
        void matchesKeywordKindPredicatesDirect() {
            assertThat(StepType.Kind.GIVEN.matches(StepKeyword.GIVEN)).isTrue();
            assertThat(StepType.Kind.GIVEN.matches(StepKeyword.WHEN)).isFalse();
            assertThat(StepType.Kind.GIVEN.matches(StepKeyword.AND)).isTrue();
            assertThat(StepType.Kind.GIVEN.matches(StepKeyword.BUT)).isTrue();
            assertThat(StepType.Kind.GIVEN.matches(StepKeyword.STAR)).isTrue();
            assertThat(StepType.Kind.GIVEN.matches(null)).isTrue();
            assertThat(StepType.Kind.ANY.matches(StepKeyword.THEN)).isTrue();
        }

        @Test
        void disambiguatesNoneAgainstAnyAcrossNoneDataTableAndDocString() {
            GherkinLanguage language = GherkinLanguage.builder().stepTypes(List.of(
                    new StepType("none", StepType.Kind.GIVEN, "send payload", StepType.PatternKind.EXPRESSION,
                            List.of(), StepType.Argument.NONE, "", ""),
                    new StepType("any", StepType.Kind.GIVEN, "send payload", StepType.PatternKind.EXPRESSION,
                            List.of(), StepType.Argument.ANY, "", "")))
                    .build();
            String source = """
                    Feature: Disambiguate
                      Scenario: All three shapes
                        Given send payload
                        Given send payload
                          | cell |
                        Given send payload
                          \"\"\"json
                          {}
                          \"\"\"
                    """;

            assertThat(language.diagnostics(language.parse(source))).isEmpty();
        }
    }
}
