package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Tags required on every element of a kind ({@link TagType#required()}): reported where they are missing, satisfied by
 * an enclosing element, and fixed by adding them.
 */
class RequiredTagsTest {

    /** {@code @Owner(team)}: required on every feature, allowed on features and scenarios. */
    private static final TagType OWNER = new TagType("demo.Owner", "Owner", List.of("Dono"), "",
            List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
            List.of(new TagAttribute("team", AttributeType.of(AttributeType.Kind.STRING), null, List.of())),
            List.of(MetaTarget.FEATURE));

    /** {@code @Risk}: required on every scenario, allowed on features, rules and scenarios. */
    private static final TagType RISK = new TagType("demo.Risk", "Risk", List.of(), "",
            List.of(MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO), false, "", List.of(),
            List.of(MetaTarget.SCENARIO));

    /** {@code @Data}: required on every Examples table, allowed only on features. */
    private static final TagType DATA = new TagType("demo.Data", "Data", List.of(), "", List.of(MetaTarget.FEATURE),
            false, "", List.of(), List.of(MetaTarget.EXAMPLES));

    private static final GherkinLanguage LANGUAGE =
            GherkinLanguage.builder().tagTypes(List.of(OWNER, RISK, DATA)).build();

    @Nested
    class Declarations {

        @Test
        void aTagMayBeRequiredWhereAnEnclosingElementMayCarryIt() {
            assertThat(DATA.requiredOn(MetaTarget.EXAMPLES)).isTrue();
            assertThat(DATA.requiredOn(MetaTarget.FEATURE)).isFalse();
            assertThat(new TagType("t", "T", List.of(), "", List.of(MetaTarget.RULE), false, "", List.of())
                    .required()).isEmpty();
        }

        @Test
        void aTagCannotBeRequiredWhereNothingMayCarryIt() {
            assertThatThrownBy(() -> new TagType("t", "T", List.of(), "",
                            List.of(MetaTarget.SCENARIO), false, "", List.of(), List.of(MetaTarget.RULE)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("required on every rule");
        }
    }

    @Nested
    class SyntaxTrees {

        @Test
        void everyElementMissingARequiredTagIsReportedAtItsKeyword() {
            String text = """
                    Feature: Checkout
                      Scenario: Pay
                        Given a cart

                      Rule: Refunds
                        Scenario Outline: Refund <n>
                          Given a refund
                          Examples:
                            | n |
                            | 1 |
                    """;
            SyntaxTree tree = LANGUAGE.parse(text);

            assertThat(missing(tree)).containsExactly(
                    tuple("Owner", "FEATURE", "Feature"),
                    tuple("Risk", "SCENARIO", "Scenario"),
                    tuple("Risk", "SCENARIO", "Scenario Outline"),
                    tuple("Data", "EXAMPLES", "Examples"));
        }

        @Test
        void aTagOnAnEnclosingElementOrUnderAnAliasSatisfiesTheRequirement() {
            SyntaxTree tree = LANGUAGE.parse("""
                    # extended: true
                    @Dono(team = "payments") @Data
                    Feature: Checkout
                      @Risk
                      Rule: Refunds
                        Scenario: Refund
                          Given a refund
                    """);

            assertThat(missing(tree)).isEmpty();
        }

        @Test
        void theMessageNamesTheTagAndTheElement() {
            Diagnostic diagnostic = LANGUAGE.diagnostics(LANGUAGE.parse("Feature: Checkout\n")).stream()
                    .filter(found -> found.problem() == Problem.META_TAG_MISSING)
                    .findFirst()
                    .orElseThrow();

            assertThat(diagnostic.message()).isEqualTo("@Owner is required on every feature");
            assertThat(diagnostic.severity()).isEqualTo(Diagnostic.Severity.ERROR);
            assertThat(Problem.META_TAG_MISSING.group()).isEqualTo(Problem.Group.META_TAG);
            assertThat(Problem.META_TAG_MISSING.message(Diagnostic.argumentMap("tag", "Data", "target", "EXAMPLES")))
                    .isEqualTo("@Data is required on every Examples table");
        }

        @Test
        void requirementsApplyWithoutStrictTags() {
            assertThat(LANGUAGE.strictTags()).isFalse();
            assertThat(missing(LANGUAGE.parse("Feature: Checkout\n"))).isNotEmpty();
        }

        private static List<Tuple> missing(SyntaxTree tree) {
            String text = tree.text();
            return LANGUAGE.diagnostics(tree).stream()
                    .filter(diagnostic -> diagnostic.problem() == Problem.META_TAG_MISSING)
                    .map(diagnostic -> tuple(diagnostic.arguments().get("tag"), diagnostic.arguments().get("target"),
                            text.substring(diagnostic.offset(), diagnostic.end())))
                    .toList();
        }
    }

    @Nested
    class QuickFixesForMissingTags {

        @Test
        void addsTheTagWithItsRequiredAttributesAndTheExtendedHeader() {
            String fixed = applyFix("""
                    Feature: Checkout
                      Scenario: Pay
                        Given a cart
                    """, "Owner");

            assertThat(fixed).isEqualTo("""
                    # extended: true
                    @Owner(team = "")
                    Feature: Checkout
                      Scenario: Pay
                        Given a cart
                    """);
        }

        @Test
        void addsTheTagAboveTheElementKeepingItsIndentAndTags() {
            String fixed = applyFix("""
                    @Owner @Data
                    Feature: Checkout
                      @smoke
                      Scenario: Pay
                        Given a cart
                    """, "Risk");

            assertThat(fixed).isEqualTo("""
                    @Owner @Data
                    Feature: Checkout
                      @smoke
                      @Risk
                      Scenario: Pay
                        Given a cart
                    """);
        }

        @Test
        void addsTheTagToTheInnermostEnclosingElementThatMayCarryIt() {
            String fixed = applyFix("""
                    @Owner
                    Feature: Checkout
                      @Risk
                      Scenario Outline: Pay <n>
                        Given a cart
                        Examples:
                          | n |
                          | 1 |
                    """, "Data");

            assertThat(fixed).isEqualTo("""
                    @Owner
                    @Data
                    Feature: Checkout
                      @Risk
                      Scenario Outline: Pay <n>
                        Given a cart
                        Examples:
                          | n |
                          | 1 |
                    """);
        }

        @Test
        void theFixIsTitledByTheTagAndResolvesTheProblem() {
            SyntaxTree tree = LANGUAGE.parse("""
                    # extended: true
                    @Owner(team = "payments") @Data
                    Feature: Checkout
                      Scenario: Pay
                        Given a cart
                    """);
            QuickFixes.Fix fix = fixFor(tree, "Risk");

            assertThat(fix.kind()).isEqualTo(QuickFixes.Kind.ADD_REQUIRED_TAG);
            assertThat(fix.title()).isEqualTo("Add @Risk");
            assertThat(fix.preferred()).isTrue();
            SyntaxTree fixed = LANGUAGE.parse(TextEdit.apply(tree.text(), fix.edits()));
            assertThat(LANGUAGE.diagnostics(fixed)).isEmpty();
        }

        private static String applyFix(String text, String tag) {
            SyntaxTree tree = LANGUAGE.parse(text);
            return TextEdit.apply(text, fixFor(tree, tag).edits());
        }

        private static QuickFixes.Fix fixFor(SyntaxTree tree, String tag) {
            return QuickFixes.of(LANGUAGE, tree).stream()
                    .filter(fix -> fix.kind() == QuickFixes.Kind.ADD_REQUIRED_TAG && tag.equals(fix.arguments().get("tag")))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no fix adding @" + tag));
        }
    }

    @Nested
    class Features {

        private final MetaTagValidator validator = MetaTagValidator.of(List.of(OWNER, RISK, DATA));

        @Test
        void everyElementMissingARequiredTagIsAViolationAtTheElement() {
            Examples examples = Examples.builder().headers("n").rows(List.of(List.of("1"))).line(9).column(7).build();
            Scenario outline = Scenario.builder().name("Refund <n>").examples(List.of(examples)).line(6).column(5)
                    .build();
            Rule rule = Rule.builder().name("Refunds").tags(List.of(Tag.of("Risk"))).scenarios(List.of(outline))
                    .line(5).column(3).build();
            Scenario pay = Scenario.builder().name("Pay").line(2).column(3).build();
            Feature feature = Feature.builder().name("Checkout").scenarios(List.of(pay)).rules(List.of(rule)).line(1)
                    .column(1).build();

            assertThat(validator.validate(feature))
                    .extracting(MetaTagViolation::kind, MetaTagViolation::tag, MetaTagViolation::target,
                            MetaTagViolation::line, MetaTagViolation::column)
                    .containsExactly(
                            tuple(MetaTagViolation.Kind.MISSING, "Owner", MetaTarget.FEATURE, 1, 1),
                            tuple(MetaTagViolation.Kind.MISSING, "Risk", MetaTarget.SCENARIO, 2, 3),
                            tuple(MetaTagViolation.Kind.MISSING, "Data", MetaTarget.EXAMPLES, 9, 7));
        }

        @Test
        void tagsOnEnclosingElementsSatisfyTheRequirements() {
            Scenario pay = Scenario.builder().name("Pay").tags(List.of(Tag.of("Risk"))).build();
            Feature feature = Feature.builder().name("Checkout")
                    .tags(List.of(Tag.of("Owner", Map.of("team", "payments")), Tag.of("Data")))
                    .scenarios(List.of(pay))
                    .build();

            assertThat(validator.validate(feature)).isEmpty();
        }
    }
}
