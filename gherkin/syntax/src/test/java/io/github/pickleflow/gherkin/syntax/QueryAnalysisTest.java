package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QueryAnalysisTest {

    private static final List<TagType> TAGS = List.of(
            new TagType("tags.Smoke", "Smoke", List.of(), "Smoke suite",
                    List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "", List.of()),
            new TagType("tags.Priority", "Priority", List.of(), "Priority level",
                    List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
                    List.of(TagAttribute.of("level", AttributeType.enumOf("Level", List.of("LOW", "HIGH")),
                            "LOW"))));

    @Test
    void reportsUnknownTagsAsAskedAndUnknownAttributesAlways() {
        String query = "@wip and @Jira(PAY-402) and @Owner(team = core) and @Priority(bad = 1)";

        assertThat(QueryAnalysis.validate(query, TAGS, QueryAnalysis.UnknownTags.IGNORED))
                .extracting(QueryAnalysis.Issue::code).containsExactly("QUERY_UNKNOWN_ATTRIBUTE");
        assertThat(QueryAnalysis.validate(query, TAGS, QueryAnalysis.UnknownTags.REPORTED_WHEN_FILTERED))
                .extracting(issue -> query.substring(issue.offset(), issue.end()))
                .containsExactly("@Jira", "@Owner", "bad");
        assertThat(QueryAnalysis.validate(query, TAGS, QueryAnalysis.UnknownTags.REPORTED))
                .extracting(issue -> query.substring(issue.offset(), issue.end()))
                .containsExactly("@wip", "@Jira", "@Owner", "bad");
        assertThat(QueryAnalysis.validate(query, TAGS)).hasSize(4);
    }

    @Test
    void reportsUnknownTagsAsAskedWhenNoneAreDeclared() {
        String query = "@wip and @Owner(team = core)";

        assertThat(QueryAnalysis.validate(query, List.of(), QueryAnalysis.UnknownTags.REPORTED))
                .extracting(issue -> query.substring(issue.offset(), issue.end()))
                .containsExactly("@wip", "@Owner");
        assertThat(QueryAnalysis.validate(query, List.of(), QueryAnalysis.UnknownTags.REPORTED_WHEN_FILTERED))
                .extracting(issue -> query.substring(issue.offset(), issue.end()))
                .containsExactly("@Owner");
        assertThat(QueryAnalysis.validate(query, List.of(), QueryAnalysis.UnknownTags.IGNORED)).isEmpty();
        assertThat(QueryAnalysis.validate(query, List.of())).as("syntax only").isEmpty();
        assertThat(QueryAnalysis.validate("@wip and", List.of())).extracting(QueryAnalysis.Issue::code)
                .containsExactly("QUERY_SYNTAX_ERROR");
    }

    @Test
    void highlightsValidatesCompletesAndMatchesScenarios() {
        String query = "@Priority(level = HIGH) and not @Smoke";
        assertThat(QueryAnalysis.highlights(query))
                .extracting(QueryAnalysis.Highlight::kind)
                .contains(QueryAnalysis.HighlightKind.TAG,
                        QueryAnalysis.HighlightKind.ATTRIBUTE,
                        QueryAnalysis.HighlightKind.OPERATOR,
                        QueryAnalysis.HighlightKind.VALUE,
                        QueryAnalysis.HighlightKind.KEYWORD);

        assertThat(QueryAnalysis.validate(query, TAGS)).isEmpty();
        assertThat(QueryAnalysis.validate("@MissingTag", TAGS))
                .singleElement().extracting(QueryAnalysis.Issue::code).isEqualTo("QUERY_UNKNOWN_TAG");
        assertThat(QueryAnalysis.validate("@Priority(bad = 1)", TAGS))
                .singleElement().extracting(QueryAnalysis.Issue::code).isEqualTo("QUERY_UNKNOWN_ATTRIBUTE");
        assertThat(QueryAnalysis.validate("@Priority(", TAGS))
                .singleElement().extracting(QueryAnalysis.Issue::code).isEqualTo("QUERY_SYNTAX_ERROR");

        assertThat(QueryAnalysis.completions("@Sm", 3, TAGS))
                .extracting(QueryAnalysis.Completion::label).contains("@Smoke");
        String partialAttr = "@Priority(lev";
        assertThat(QueryAnalysis.completions(partialAttr, partialAttr.length(), TAGS))
                .extracting(QueryAnalysis.Completion::label).contains("level");
        String partialEnum = "@Priority(level = H";
        assertThat(QueryAnalysis.completions(partialEnum, partialEnum.length(), TAGS))
                .extracting(QueryAnalysis.Completion::label).containsExactly("HIGH");

        String feature = """
                # extended: true
                Feature: Shop
                  @Priority(level = "HIGH")
                  Scenario: Checkout
                    Given ready

                  @Priority(level = "HIGH")
                  @Smoke
                  Scenario: Quick Smoke
                    Given ready
                """;
        SyntaxTree tree = GherkinLanguage.standard().parse(feature);
        assertThat(QueryAnalysis.matchingScenarios(tree, query))
                .extracting(DocumentOutline.RunTarget::name)
                .containsExactly("Checkout");
    }

    @Test
    void matchingScenariosTreatsTagAliasesAsTheCanonicalName() {
        TagType flaky = new TagType("tags.Flaky", "Flaky", List.of("Retry"), "Flaky suite",
                List.of(MetaTarget.SCENARIO), false, "", List.of());
        List<TagType> tags = List.of(flaky);
        SyntaxTree tree = GherkinLanguage.standard().parse("""
                Feature: Alias
                  @Retry
                  Scenario: Alias spelled
                    Given ready

                  @Flaky
                  Scenario: Canonical spelled
                    Given ready
                """);

        assertThat(QueryAnalysis.matchingScenarios(tree, "@Flaky", tags))
                .extracting(DocumentOutline.RunTarget::name)
                .containsExactly("Alias spelled", "Canonical spelled");
        assertThat(QueryAnalysis.matchingScenarios(tree, "@Retry", tags))
                .extracting(DocumentOutline.RunTarget::name)
                .containsExactly("Alias spelled", "Canonical spelled");
        assertThat(QueryAnalysis.matchingScenarios(tree, "not @Flaky", tags)).isEmpty();
    }
}
