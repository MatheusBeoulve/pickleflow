package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;

class ScenarioRefactoringsTest {

    @Test
    void movesTheSharedLeadingStepsIntoANewBackgroundGivingAnAndTheKeywordItStoodFor() {
        String feature = """
                Feature: Cart
                  # the cart's scenarios
                  Scenario: Add
                    Given a signed in user
                    And an empty cart
                    When they add a book

                  @slow
                  Scenario: Remove
                    Given a signed in user
                      And an empty cart
                    And a saved book
                    When they remove it
                """;

        assertThat(refactor(feature, "Add", ScenarioRefactorings::moveToBackground)).isEqualTo("""
                Feature: Cart
                  # the cart's scenarios
                  Background:
                    Given a signed in user
                    And an empty cart

                  Scenario: Add
                    When they add a book

                  @slow
                  Scenario: Remove
                    Given a saved book
                    When they remove it
                """);
    }

    @Test
    void appendsTheSharedStepsToARulesBackgroundAtItsIndentation() {
        String feature = """
                Feature: Cart
                  Rule: Books
                    Background:
                        Given a shop
                    Scenario: Add
                      Given a user
                      When they add a book
                    Scenario: Remove
                      Given a user
                      When they remove a book
                """;

        assertThat(refactor(feature, "Remove", ScenarioRefactorings::moveToBackground)).isEqualTo("""
                Feature: Cart
                  Rule: Books
                    Background:
                        Given a shop
                        Given a user
                    Scenario: Add
                      When they add a book
                    Scenario: Remove
                      When they remove a book
                """);
    }

    @Test
    void movesNothingThatWouldLeaveAScenarioWithoutStepsOrChangeWhatRuns() {
        String allShared = """
                Feature: Cart
                  Scenario: Add
                    Given a user
                  Scenario: Remove
                    Given a user
                    When they remove a book
                """;
        assertThat(edits(allShared, "Add", ScenarioRefactorings::moveToBackground)).isEmpty();

        String withRules = """
                Feature: Cart
                  Scenario: Add
                    Given a user
                    When they add a book
                  Scenario: Remove
                    Given a user
                    When they remove a book
                  Rule: Later
                    Scenario: Keep
                      When they keep it
                """;
        assertThat(edits(withRules, "Add", ScenarioRefactorings::moveToBackground)).isEmpty();

        String outlineColumn = """
                Feature: Cart
                  Scenario Outline: Add
                    Given a <kind> user
                    When they add a book
                    Examples:
                      | kind |
                      | new  |
                  Scenario: Remove
                    Given a <kind> user
                    When they remove a book
                """;
        assertThat(edits(outlineColumn, "Remove", ScenarioRefactorings::moveToBackground)).isEmpty();
    }

    @Test
    void inlinesABackgroundIntoEachScenarioAndRemovesIt() {
        String feature = """
                Feature: Cart
                  Background:
                    Given a shop
                    And a user

                  Scenario: Add
                    When they add a book
                  Rule: Returns
                    Scenario: Return
                      When they return a book
                  Scenario: Empty
                """;

        assertThat(refactor(feature, "a shop", ScenarioRefactorings::inlineBackground)).isEqualTo("""
                Feature: Cart
                  Scenario: Add
                    Given a shop
                    And a user
                    When they add a book
                  Rule: Returns
                    Scenario: Return
                      Given a shop
                      And a user
                      When they return a book
                  Scenario: Empty
                    Given a shop
                    And a user
                """);
    }

    @Test
    void inlinesNoBackgroundWhoseRuleHasItsOwnOrThatHasADescription() {
        String ruleBackground = """
                Feature: Cart
                  Background:
                    Given a shop
                  Rule: Returns
                    Background:
                      Given a user
                    Scenario: Return
                      When they return a book
                """;
        assertThat(edits(ruleBackground, "a shop", ScenarioRefactorings::inlineBackground)).isEmpty();

        String described = """
                Feature: Cart
                  Background:
                    Every scenario needs a shop.
                    Given a shop
                  Scenario: Add
                    When they add a book
                """;
        assertThat(edits(described, "a shop", ScenarioRefactorings::inlineBackground)).isEmpty();
    }

    @Test
    void mergesTheScenariosDifferingOnlyInValuesIntoAnOutlineNamedAfterThem() {
        String feature = """
                Feature: Cart
                  Scenario: Add one book
                    Given the cart holds 0 items
                    When I add 1 copy of "Dune"
                    Then the cart holds 1 items

                  Scenario: Remove
                    When I remove everything

                  Scenario: Add two books
                    Given the cart holds 0 items
                    When I add 2 copy of "Dune|II"
                    Then the cart holds 2 items
                """;

        assertThat(refactor(feature, "Add one", ScenarioRefactorings::mergeIntoOutline)).isEqualTo("""
                Feature: Cart
                  Scenario Outline: <scenario>
                    Given the cart holds 0 items
                    When I add <value1> copy of "<value2>"
                    Then the cart holds <value3> items

                    Examples:
                      | scenario      | value1 | value2   | value3 |
                      | Add one book  | 1      | Dune     | 1      |
                      | Add two books | 2      | Dune\\|II | 2      |

                  Scenario: Remove
                    When I remove everything
                """);
    }

    @Test
    void keepsTheNameTheMergedScenariosShare() {
        String feature = """
                Feature: Cart
                  Scenario: Add
                    When I add 1 book
                  Scenario: Add
                    When I add 2 book
                """;

        assertThat(refactor(feature, "Add", ScenarioRefactorings::mergeIntoOutline)).isEqualTo("""
                Feature: Cart
                  Scenario Outline: Add
                    When I add <value> book

                    Examples:
                      | value |
                      | 1     |
                      | 2     |
                """);
    }

    @Test
    void mergesNoScenariosThatDifferInMoreThanValues() {
        String tagged = """
                Feature: Cart
                  @slow
                  Scenario: Add
                    When I add 1 book
                  Scenario: Add more
                    When I add 2 book
                """;
        assertThat(edits(tagged, "Add more", ScenarioRefactorings::mergeIntoOutline)).isEmpty();

        String alike = """
                Feature: Cart
                  Scenario: Add
                    When I add 1 book
                  Scenario: Add again
                    When I add 1 book
                """;
        assertThat(edits(alike, "Add again", ScenarioRefactorings::mergeIntoOutline)).isEmpty();

        String words = """
                Feature: Cart
                  Scenario: Add
                    When I add AAA-1111 to the cart's list
                  Scenario: Add more
                    When I add AAA-2222 to the cart's list
                """;
        assertThat(edits(words, "Add more", ScenarioRefactorings::mergeIntoOutline)).isEmpty();
    }

    private static List<TextEdit> edits(String text, String at,
                                        BiFunction<SyntaxTree, Integer, List<TextEdit>> refactoring) {
        return refactoring.apply(GherkinLanguage.standard().parse(text), text.indexOf(at));
    }

    private static String refactor(String text, String at,
                                   BiFunction<SyntaxTree, Integer, List<TextEdit>> refactoring) {
        List<TextEdit> edits = edits(text, at, refactoring);
        assertThat(edits).isNotEmpty();
        return TextEdit.apply(text, edits);
    }
}
