package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

/**
 * Enter as the user presses it: the new line goes where its content belongs, as the lines before are indented, inside
 * what the line before opens; a second Enter ends the scenario or Background, back at the column of its keyword.
 */
public class ExtendedGherkinEnterIntegrationTest extends BasePlatformTestCase {

    public void testEnterAfterAFeatureGoesToItsSections() {
        assertEnter("Feature: F<caret>\n", "Feature: F\n  <caret>\n");
    }

    public void testEnterAfterAScenarioGoesToItsSteps() {
        assertEnter("Feature: F\n  Scenario: S<caret>\n", "Feature: F\n  Scenario: S\n    <caret>\n");
        assertEnter("Feature: F\n  Scenario: S<caret>", "Feature: F\n  Scenario: S\n    <caret>");
        assertEnter("Feature: F\n\n  Scenario: S<caret>\n", "Feature: F\n\n  Scenario: S\n    <caret>\n");
        assertEnter("# language: en\nFeature: F\n  Scenario: S<caret>\n",
                "# language: en\nFeature: F\n  Scenario: S\n    <caret>\n");
    }

    public void testEnterAfterAScenarioWithoutANameGoesToItsSteps() {
        // as keyword completion leaves it, with the space after the colon
        assertEnter("Feature: F\n  Scenario: <caret>\n", "Feature: F\n  Scenario: \n    <caret>\n");
        assertEnter("Feature: F\n  Scenario:<caret>\n", "Feature: F\n  Scenario:\n    <caret>\n");
    }

    public void testEnterAfterAScenarioWithContentBelowGoesToItsSteps() {
        assertEnter("Feature: F\n  Scenario: S<caret>\n    Given a\n",
                "Feature: F\n  Scenario: S\n    <caret>\n    Given a\n");
        assertEnter("Feature: F\n  Scenario: S<caret>\n  Scenario: T\n    Given a\n",
                "Feature: F\n  Scenario: S\n    <caret>\n  Scenario: T\n    Given a\n");
    }

    public void testEnterAfterEveryKindOfScenarioGoesToItsSteps() {
        assertEnter("Feature: F\n  Background:<caret>\n", "Feature: F\n  Background:\n    <caret>\n");
        assertEnter("Feature: F\n  Scenario Outline: S<caret>\n", "Feature: F\n  Scenario Outline: S\n    <caret>\n");
        assertEnter("Feature: F\n  @t\n  Scenario: S<caret>\n", "Feature: F\n  @t\n  Scenario: S\n    <caret>\n");
        assertEnter("Feature: F\n  Rule: R\n    Scenario: S<caret>\n",
                "Feature: F\n  Rule: R\n    Scenario: S\n      <caret>\n");
    }

    public void testEnterAfterAStepOrDescriptionStaysBesideIt() {
        assertEnter("Feature: F\n  Scenario: S\n    Given a<caret>\n",
                "Feature: F\n  Scenario: S\n    Given a\n    <caret>\n");
        assertEnter("Feature: F\n  Scenario: S\n    some description<caret>\n",
                "Feature: F\n  Scenario: S\n    some description\n    <caret>\n");
    }

    public void testASecondEnterEndsTheScenarioWhateverItHolds() {
        assertEnterTwice("Feature: F\n  Scenario: S\n    Given a\n    When b\n    Then c<caret>\n",
                "Feature: F\n  Scenario: S\n    Given a\n    When b\n    Then c\n\n  <caret>\n");
        assertEnterTwice("Feature: F\n  Scenario: S\n    Given a<caret>\n",
                "Feature: F\n  Scenario: S\n    Given a\n\n  <caret>\n");
        assertEnterTwice("Feature: F\n  Scenario: S\n    Then c\n      | x |<caret>\n",
                "Feature: F\n  Scenario: S\n    Then c\n      | x |\n\n  <caret>\n");
        assertEnterTwice("Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Then b<caret>\n",
                "Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Then b\n\n  <caret>\n");
        assertEnterTwice("Feature: F\n  Rule: R\n    Scenario: S\n      Given a<caret>\n",
                "Feature: F\n  Rule: R\n    Scenario: S\n      Given a\n\n    <caret>\n");
    }

    public void testScenarioNamesAreListedWithTwoEnters() {
        myFixture.configureByText("names.feature", "Feature: F\n  Scenario: A<caret>\n");
        myFixture.type("\n\nScenario: B\n\nScenario: C");
        String text = myFixture.getEditor().getDocument().getText().replaceAll("(?m)^[ \t]+$", "");
        assertEquals("Feature: F\n  Scenario: A\n\n  Scenario: B\n\n  Scenario: C\n", text);
    }

    public void testASecondEnterAfterAnExamplesTableGoesToTheNextScenario() {
        String outline = "Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Examples:\n      | x |\n";
        assertEnterTwice(outline + "      | 1 |<caret>\n", outline + "      | 1 |\n\n  <caret>\n");
    }

    public void testEnterKeepsTheIndentationInPlaceForAnOutlineAfterARule() {
        // as in pickleflow-execution-it's checkout.feature: Gherkin puts the outline in the rule, the file does not
        String outline = """
                # extended: true
                Feature: Store Checkout Lifecycle

                  Background:
                    Given a configured tenant ${tenant:acme}

                  Rule: Parallel Isolation and Concurrency Rules

                    @BrowserPool
                    Scenario: Pooled browser session three
                      Given the catalog includes SKU-503
                      Then the checkout completes for tenant acme

                  Scenario Outline: Stocked catalog outline for <sku>
                    Given a stocked table:
                      | sku   | qty |
                      | <sku> | 1   |
                    Then only one item <sku> is in the scenario cart

                    Examples:
                      | sku     |
                      | SKU-601 |
                      | SKU-602 |""";
        myFixture.configureByText("checkout.feature", outline + "<caret>\n\n\n");
        myFixture.type('\n');
        assertEquals("another row, at the table's column", "      ", caretLineIndent());
        myFixture.type('\n');
        assertEquals("the next scenario, at the other scenarios' column", "  ", caretLineIndent());
    }

    public void testEnterFollowsAnUnusualIndentation() {
        assertEnter("Feature: F\n   Scenario: S<caret>\n", "Feature: F\n   Scenario: S\n     <caret>\n");
        assertEnterTwice("Feature: F\n   Scenario: S\n        Given a\n        Then b<caret>\n",
                "Feature: F\n   Scenario: S\n        Given a\n        Then b\n\n   <caret>\n");
    }

    private String caretLineIndent() {
        var document = myFixture.getEditor().getDocument();
        int caret = myFixture.getCaretOffset();
        return document.getText().substring(document.getLineStartOffset(document.getLineNumber(caret)), caret);
    }

    public void testASecondEnterAfterABackgroundGoesToTheFirstScenario() {
        assertEnterTwice("Feature: F\n  Background:\n    Given a<caret>\n",
                "Feature: F\n  Background:\n    Given a\n\n  <caret>\n");
    }

    public void testASecondEnterInADocStringKeepsItsIndentation() {
        assertEnterTwice("Feature: F\n  Scenario: S\n    Then c\n      \"\"\"\n      x<caret>\n      \"\"\"\n",
                "Feature: F\n  Scenario: S\n    Then c\n      \"\"\"\n      x\n\n      <caret>\n      \"\"\"\n");
    }

    public void testCompletionAfterASecondEnterOffersTheNextSections() {
        assertEnterTwice("Feature: F\n  Background:\n    Given a<caret>\n",
                "Feature: F\n  Background:\n    Given a\n\n  <caret>\n");
        LookupElement[] afterBackground = myFixture.complete(CompletionType.BASIC);
        assertNotNull("a lookup opens", afterBackground);
        assertEquals("Scenario: ", afterBackground[0].getLookupString());

        assertEnterTwice("Feature: F\n  Scenario: S\n    Given a<caret>\n",
                "Feature: F\n  Scenario: S\n    Given a\n\n  <caret>\n");
        LookupElement[] afterAStep = myFixture.complete(CompletionType.BASIC);
        assertNotNull("a lookup opens", afterAStep);
        assertEquals("Scenario: ", afterAStep[0].getLookupString());
    }

    /**
     * Presses Enter twice and compares, leaving out the indentation IntelliJ keeps on the blank line until the file is
     * saved.
     */
    private void assertEnterTwice(String before, String after) {
        myFixture.configureByText("enter.feature", before);
        myFixture.type('\n');
        myFixture.type('\n');
        String text = myFixture.getEditor().getDocument().getText();
        int caret = myFixture.getCaretOffset();
        String actual = (text.substring(0, caret) + "<caret>" + text.substring(caret)).replaceAll("(?m)^[ \t]+$", "");
        assertEquals(after, actual);
    }

    private void assertEnter(String before, String after) {
        myFixture.configureByText("enter.feature", before);
        myFixture.type('\n');
        myFixture.checkResult(after);
    }
}
