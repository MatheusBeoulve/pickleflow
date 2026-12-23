package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QuerySelectionsTest {

    private static final String TEXT = """
            @web
            Feature: Shop

              @db
              Scenario: Pay
                Given a cart

              Scenario Outline: Refund
                Given a <thing>

                @db
                Examples: Stored
                  | thing |
                  | order |

                Examples: Fresh
                  | thing |
                  | cart  |

              @slow
              Rule: Returns

                Scenario: Return
                  Given a parcel

                  Given a parcel
            """;

    private final GherkinLanguage language = GherkinLanguage.builder().build();
    private final SyntaxTree tree = language.parse(TEXT);

    @Test
    void aFeatureIsSelectedByItsOwnTags() {
        SyntaxNode feature = node(NodeKind.FEATURE, "Feature: Shop");
        assertThat(QuerySelections.selects(tree, feature, "@web")).isTrue();
        assertThat(QuerySelections.selects(tree, feature, "@db")).isFalse();
        assertThat(QuerySelections.selects(tree, feature, "")).isTrue();
    }

    @Test
    void aScenarioIsSelectedByTheTagsItInherits() {
        SyntaxNode pay = node(NodeKind.SCENARIO, "Scenario: Pay");
        assertThat(QuerySelections.selects(tree, pay, "@web AND @db")).isTrue();
        assertThat(QuerySelections.selects(tree, pay, "@slow")).isFalse();

        SyntaxNode ret = node(NodeKind.SCENARIO, "Scenario: Return");
        assertThat(QuerySelections.selects(tree, ret, "@web AND @slow")).isTrue();
    }

    @Test
    void anOutlineIsSelectedWhenOneOfItsExamplesIs() {
        SyntaxNode refund = node(NodeKind.SCENARIO, "Scenario Outline: Refund");
        assertThat(QuerySelections.selects(tree, refund, "@db")).isTrue();
        assertThat(QuerySelections.selects(tree, refund, "@slow")).isFalse();
    }

    @Test
    void aRuleIsSelectedByItsFeaturesTagsAndItsOwn() {
        SyntaxNode rule = node(NodeKind.RULE, "Rule: Returns");
        assertThat(QuerySelections.selects(tree, rule, "@web AND @slow")).isTrue();
        assertThat(QuerySelections.selects(tree, rule, "@db")).isFalse();
    }

    @Test
    void anExpressionThatDoesNotParseOrAnotherKindOfNodeSelectsNothing() {
        assertThat(QuerySelections.selects(tree, node(NodeKind.FEATURE, "Feature: Shop"), "@web AND")).isFalse();
        assertThat(QuerySelections.selects(tree, node(NodeKind.STEP, "Given a cart"), "")).isFalse();
    }

    @Test
    void theNodesOfAKindAQuerySelectsAreFoundWithOneParse() {
        assertThat(QuerySelections.selected(tree, NodeKind.SCENARIO, "@db").stream().map(SyntaxNode::offset).toList())
                .containsExactly(TEXT.indexOf("Scenario: Pay") - "@db\n  ".length(),
                        TEXT.indexOf("Scenario Outline: Refund"));
        assertThat(QuerySelections.selected(tree, NodeKind.SCENARIO, "")).hasSize(3);
        assertThat(QuerySelections.selected(tree, NodeKind.RULE, "@slow")).hasSize(1);
        assertThat(QuerySelections.selected(tree, NodeKind.FEATURE, "@web AND")).as("does not parse").isEmpty();
    }

    private SyntaxNode node(NodeKind kind, String at) {
        int offset = TEXT.indexOf(at);
        SyntaxNode found = null;
        for (SyntaxNode node : tree.nodesAt(offset)) {
            if (node.kind() == kind) {
                found = node;
            }
        }
        assertThat(found).as("%s at '%s'", kind, at).isNotNull();
        return found;
    }
}
