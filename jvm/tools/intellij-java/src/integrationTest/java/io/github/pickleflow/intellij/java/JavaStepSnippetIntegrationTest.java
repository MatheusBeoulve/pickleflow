package io.github.pickleflow.intellij.java;

import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;

import java.awt.datatransfer.DataFlavor;

/**
 * "Copy step definition": the definition of a step no definition matches, copied for the user to paste where it
 * belongs, no file changed; written in Java here, failing until it is written.
 */
public class JavaStepSnippetIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    private static final String GLUE = """
            package demo;
            import io.github.pickleflow.glue.annotation.api.*;
            public class CartSteps {
                @Given("an empty cart")
                public void anEmptyCart() {}
            }
            """;

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
    }

    public void testTheFixCopiesTheStepDefinitionAndChangesNoFile() throws Exception {
        PsiClass glue = myFixture.addClass(GLUE);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                    When customer pays 42 for "book"
                """);
        String featureText = feature.getText();
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(featureText.indexOf("customer pays"));

        myFixture.launchAction(myFixture.findSingleIntention(
                "Copy step definition 'customer pays {int} for {string}'"));

        assertEquals("""
                @When("customer pays {int} for {string}")
                public void %s(int arg1, String arg2) {
                    throw new UnsupportedOperationException("Step not written yet");
                }
                """.formatted(JavaStepSnippet.methodName(skeleton(feature, "customer pays").words())),
                CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
        assertEquals("the feature is as it was", featureText, feature.getText());
        assertEquals("the glue is as it was", GLUE, glue.getContainingFile().getText());
    }

    public void testAStepIsPendingUntilWrittenWhenTheRunsPendingExceptionIsThere() {
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public class PendingException extends RuntimeException {}
                """);
        myFixture.addClass(GLUE);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Then the receipt reads:
                      \"""
                      paid
                      \"""
                """);

        assertEquals("""
                @Then("the receipt reads:")
                public void theReceiptReads(DocString docString) {
                    throw new PendingException();
                }
                """, snippet(feature, "the receipt"));
    }

    public void testAStepUnderAnyKeywordIsDefinedForAnyKeyword() {
        myFixture.addClass(GLUE);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    * the cart is paid
                """);

        assertTrue(snippet(feature, "the cart").startsWith("@Step(\"the cart is paid\")\n"));
    }

    private String snippet(PsiFile feature, String stepTextPart) {
        String snippet = new JavaStepSnippet().snippet(getProject(), feature, skeleton(feature, stepTextPart));
        assertNotNull(snippet);
        return snippet;
    }

    private StepSnippets.Skeleton skeleton(PsiFile feature, String stepTextPart) {
        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature);
        return analysis.language()
                .stepSnippetAt(analysis.tree(), feature.getText().indexOf(stepTextPart))
                .orElseThrow();
    }
}
