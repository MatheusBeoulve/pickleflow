package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.Lookup;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.template.impl.TemplateManagerImpl;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.psi.PsiFile;
import com.intellij.psi.statistics.StatisticsManager;
import com.intellij.psi.statistics.impl.StatisticsManagerImpl;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.List;

/**
 * Completion as the user sees it: only the keywords that fit where the caret is, in the order the syntax module
 * ranks them, matched ignoring case; and steps inserted with a value for each argument, filled in with Tab.
 */
public class ExtendedGherkinCompletionIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());
    }

    public void testKeywordsFitTheirPlaceInTheirRankedOrder() {
        assertEquals(List.of("Given ", "When ", "Then ", "Scenario: ", "Example: ", "Scenario Outline: ",
                        "Scenario Template: ", "Rule: "),
                lookups("Feature: F\n  Scenario: S\n    <caret>\n"));
        assertEquals(List.of("Examples: ", "Scenarios: ", "Scenario: ", "Example: ", "Scenario Outline: ",
                        "Scenario Template: ", "Rule: "),
                lookups("Feature: F\n  Scenario Outline: S\n    Given a <x>\n    Examples:\n      | x |\n"
                        + "      | 1 |\n    <caret>\n"));
    }

    public void testABackgroundOffersItsContinuationsFirst() {
        assertEquals(List.of("Given ", "When ", "Then "),
                lookups("Feature: F\n  Background:\n    <caret>\n").subList(0, 3));
        assertEquals(List.of("And ", "Given ", "But ", "When ", "Then "),
                lookups("Feature: F\n  Background:\n    Given a\n    <caret>\n").subList(0, 5));
    }

    public void testTheFilesOwnScenariosRankTheKeywordsAfterAStep() {
        String scenario = "  Scenario: %s\n    Given a\n    And b\n    And c\n    When d\n    Then e\n";
        String chainsAnd = "Feature: F\n" + scenario.formatted("A") + scenario.formatted("B")
                + "  Scenario: C\n    Given a\n    <caret>\n";
        assertEquals("this file chains And after Given", List.of("And ", "When ", "Then ", "But ", "Given "),
                lookups(chainsAnd).subList(0, 5));

        String little = "Feature: F\n  Scenario: A\n    Given a\n    And b\n  Scenario: C\n    Given a\n    <caret>\n";
        assertEquals("too little evidence: the usual order", List.of("When ", "And ", "Then ", "But ", "Given "),
                lookups(little).subList(0, 5));
    }

    public void testScenariosUnderABackgroundLearnTheirFirstStepApart() {
        String source = "Feature: F\n  Background:\n    Given a shop\n"
                + "  Scenario: A\n    When I buy\n    Then I own\n"
                + "  Scenario: B\n    When I buy\n    Then I own\n"
                + "  Scenario: C\n    When I sell\n    Then I lose\n"
                + "  Scenario: D\n    <caret>\n";
        assertEquals(List.of("When ", "Given ", "Then "), lookups(source).subList(0, 3));
        assertEquals("no scenario to learn from yet", List.of("Given ", "When ", "Then "),
                lookups("Feature: F\n  Background:\n    Given a shop\n  Scenario: D\n    <caret>\n").subList(0, 3));
    }

    public void testTheColumnDecidesWhetherAScenarioGoesOn() {
        String outcome = "Feature: F\n  Scenario: S\n    Given a\n    When b\n    Then c\n";
        assertEquals(List.of("And ", "But ", "Then "), lookups(outcome + "    <caret>\n").subList(0, 3));
        assertEquals("a blank line alone does not end it", "And ", lookups(outcome + "\n    <caret>\n").get(0));

        List<String> dedented = lookups(outcome + "\n  <caret>\n");
        assertEquals(List.of("Scenario: ", "Example: ", "Scenario Outline: "), dedented.subList(0, 3));
        assertTrue("the scenario may still go on", dedented.contains("And "));
    }

    public void testKeywordsChosenBeforeDoNotOverrideTheRanking() {
        ((StatisticsManagerImpl) StatisticsManager.getInstance()).enableStatistics(getTestRootDisposable());
        for (int i = 0; i < 5; i++) {
            myFixture.configureByText("chosen" + i + ".feature", "Feature: F\n  Scenario: S\n    <caret>\n");
            select("Then ");
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
        }
        assertEquals(List.of("Given ", "When ", "Then "),
                lookups("Feature: F\n  Scenario: S\n    <caret>\n").subList(0, 3));
    }

    public void testExamplesAreOfferedOnlyInOutlines() {
        myFixture.configureByText("plain.feature", "Feature: F\n  Scenario: S\n    Given a\n    Ex<caret>\n");
        myFixture.complete(CompletionType.BASIC);
        assertTrue(myFixture.getEditor().getDocument().getText().contains("    Example: \n"));
    }

    public void testKeywordsMatchIgnoringCase() {
        myFixture.configureByText("case.feature", "Feature: F\n  Scenario: S\n    Given a\n    an<caret>\n");
        myFixture.complete(CompletionType.BASIC);
        assertTrue(myFixture.getEditor().getDocument().getText().contains("    And \n"));
    }

    public void testAStepIsInsertedWithAValueForEachArgumentFilledInWithTab() {
        register(StepType.of("cart#items", StepType.Kind.GIVEN, "I have {int} items in {string}",
                List.of(StepType.Parameter.of("count", "int"), StepType.Parameter.of("cart", "String")),
                StepType.Argument.NONE, ""));
        myFixture.configureByText("steps.feature", "Feature: F\n  Scenario: S\n    Given I h<caret>\n");
        myFixture.complete(CompletionType.BASIC);
        assertEquals("Feature: F\n  Scenario: S\n    Given I have 1 items in \"cart\"\n",
                myFixture.getEditor().getDocument().getText());

        TemplateState template = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
        assertNotNull("the arguments are a live template", template);
        myFixture.type("3");
        WriteCommandAction.runWriteCommandAction(getProject(), template::nextTab);
        myFixture.type("mine");
        WriteCommandAction.runWriteCommandAction(getProject(), template::nextTab);
        assertEquals("Feature: F\n  Scenario: S\n    Given I have 3 items in \"mine\"\n",
                myFixture.getEditor().getDocument().getText());
    }

    public void testAStepKeepsTheValuesAlreadyTypedAndOpensItsDocString() {
        register(StepType.of("cart#items", StepType.Kind.GIVEN, "I have {int} items in {string}",
                        List.of(StepType.Parameter.of("count", "int"), StepType.Parameter.of("cart", "String")),
                        StepType.Argument.NONE, ""),
                StepType.of("mail#send", StepType.Kind.WHEN, "I send the mail", List.of(),
                        StepType.Argument.DOC_STRING, ""));
        myFixture.configureByText("typed.feature", "Feature: F\n  Scenario: S\n    Given I have 12 it<caret>\n");
        myFixture.complete(CompletionType.BASIC);
        assertEquals("Feature: F\n  Scenario: S\n    Given I have 12 items in \"cart\"\n",
                myFixture.getEditor().getDocument().getText());

        myFixture.configureByText("doc.feature", "Feature: F\n  Scenario: S\n    When I s<caret>\n");
        myFixture.complete(CompletionType.BASIC);
        assertEquals("Feature: F\n  Scenario: S\n    When I send the mail\n      \"\"\"\n      \n      \"\"\"\n",
                myFixture.getEditor().getDocument().getText());
    }

    public void testTabReplacesTheRestOfTheStepAndEnterKeepsIt() {
        register(StepType.of("cart#items", StepType.Kind.GIVEN, "I have {int} items in {string}",
                        List.of(StepType.Parameter.of("count", "int"), StepType.Parameter.of("cart", "String")),
                        StepType.Argument.NONE, ""),
                StepType.of("music#hear", StepType.Kind.GIVEN, "I hear music"));

        myFixture.configureByText("tab.feature", "Feature: F\n  Scenario: S\n    Given I h<caret>ave old text\n");
        select("I have");
        myFixture.finishLookup(Lookup.REPLACE_SELECT_CHAR);
        assertEquals("Feature: F\n  Scenario: S\n    Given I have 1 items in \"cart\"\n",
                myFixture.getEditor().getDocument().getText());

        myFixture.configureByText("enter.feature", "Feature: F\n  Scenario: S\n    Given I h<caret> later\n");
        select("I hear");
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR);
        assertEquals("Feature: F\n  Scenario: S\n    Given I hear music later\n",
                myFixture.getEditor().getDocument().getText());
    }

    /** Opens the lookup and selects the item whose lookup string starts with {@code start}. */
    private void select(String start) {
        LookupElement[] elements = myFixture.completeBasic();
        assertNotNull("a lookup opens", elements);
        LookupElement element = Arrays.stream(elements)
                .filter(candidate -> candidate.getLookupString().startsWith(start))
                .findFirst()
                .orElseThrow();
        myFixture.getLookup().setCurrentItem(element);
    }

    // ---------------------------------------------------------------------------------------------------------------

    private List<String> lookups(String text) {
        myFixture.configureByText("lookups.feature", text);
        LookupElement[] elements = myFixture.complete(CompletionType.BASIC);
        assertNotNull("a lookup opens", elements);
        return Arrays.stream(elements).map(LookupElement::getLookupString).toList();
    }

    private void register(StepType... steps) {
        GherkinGlueSnapshot glue = new GherkinGlueSnapshot(
                GherkinVocabulary.builder().stepTypes(List.of(steps)).build(), List.of(), List.of(),
                id -> null, id -> null);
        ExtensionTestUtil.maskExtensions(GherkinGlueContributor.EP_NAME, List.of(new GherkinGlueContributor() {
            @Override
            public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
                return glue;
            }

            @Override
            public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
                return ModificationTracker.NEVER_CHANGED;
            }
        }), getTestRootDisposable());
    }
}
