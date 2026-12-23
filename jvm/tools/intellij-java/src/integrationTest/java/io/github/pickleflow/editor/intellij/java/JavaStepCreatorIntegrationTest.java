package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import org.jetbrains.jps.model.java.JavaResourceRootType;

import java.io.IOException;
import java.util.List;

/**
 * Where "Create step definition" puts a step: in a glue class reaching the feature, its package's first, or in a new
 * class of the feature's package under a Java source root, never among resources.
 */
public class JavaStepCreatorIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PickleFlowApiStubs.add(myFixture);
    }

    public void testTheGlueOfTheFeaturesPackageComesFirstAndGlueOutOfReachIsNotOffered() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class SharedSteps {
                    @Given("a shop")
                    public void shop() {}
                }
                """);
        myFixture.addClass("""
                package pkgA;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class ASteps {
                    @Given("a cart")
                    public void cart() {}
                }
                """);
        myFixture.addClass("""
                package pkgB;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class BSteps {
                    @Given("a till")
                    public void till() {}
                }
                """);
        PsiFile feature = myFixture.addFileToProject("pkgA/checkout-flow.feature", """
                Feature: Checkout
                  Scenario: Pay
                    Given a cart
                """);

        assertEquals(List.of("pkgA.ASteps", "demo.SharedSteps", "pkgA.CheckoutFlowSteps (new)"),
                describe(JavaStepTargets.of(feature)));
    }

    public void testANewClassGoesUnderAJavaSourceRootInTheFeaturesPackageNotAmongTheResources() throws IOException {
        VirtualFile resources = myFixture.getTempDirFixture().findOrCreateDir("resources");
        PsiTestUtil.addSourceRoot(getModule(), resources, JavaResourceRootType.TEST_RESOURCE);
        try {
            PsiFile feature = myFixture.addFileToProject("resources/features/payments/pay.feature", """
                    Feature: Pay
                      Scenario: Card
                        When the customer pays 42
                    """);
            List<JavaStepTarget> targets = JavaStepTargets.of(feature);
            assertEquals(List.of("features.payments.PaySteps (new)"), describe(targets));

            PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "pays"),
                    targets.get(0));

            assertNotNull(created);
            PsiFile glue = created.getContainingFile();
            assertEquals("/src/features/payments/PaySteps.java", glue.getVirtualFile().getPath());
            assertTrue(glue.getText(), glue.getText().contains("package features.payments;"));
            assertTrue(glue.getText(), glue.getText().contains("@When(\"the customer pays {int}\")"));
        } finally {
            PsiTestUtil.removeSourceRoot(getModule(), resources);
        }
    }

    public void testAStepUnderAnyKeywordIsDefinedForAnyKeyword() {
        PsiFile feature = myFixture.addFileToProject("pkgA/cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    * the cart is paid
                """);

        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "the cart"),
                JavaStepTargets.of(feature).get(0));

        assertNotNull(created);
        assertTrue(created.getText(), created.getText().startsWith("@Step(\"the cart is paid\")"));
    }

    public void testAClassOfTheNewClassesNameWithoutStepsGetsTheStep() {
        PsiClass existing = myFixture.addClass("""
                package pkgA;
                public class CartSteps {
                }
                """);
        PsiFile feature = myFixture.addFileToProject("pkgA/cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                """);
        List<JavaStepTarget> targets = JavaStepTargets.of(feature);
        assertEquals(List.of("pkgA.CartSteps (new)"), describe(targets));

        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton(feature, "an empty"),
                targets.get(0));

        assertNotNull(created);
        assertEquals(existing, created.getContainingClass());
    }

    public void testTheNewClassIsNamedAfterTheFeatureFile() {
        assertEquals("CartSteps", JavaStepTargets.className("cart.feature"));
        assertEquals("CheckoutFlowSteps", JavaStepTargets.className("checkout-flow.feature"));
        assertEquals("Feature2faSteps", JavaStepTargets.className("2fa.feature"));
        assertEquals("FeatureSteps", JavaStepTargets.className("-.feature"));
    }

    private StepSnippets.Skeleton skeleton(PsiFile feature, String stepTextPart) {
        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature);
        return analysis.language()
                .stepSnippetAt(analysis.tree(), feature.getText().indexOf(stepTextPart))
                .orElseThrow();
    }

    /** Such as {@code pkgA.ASteps}, or {@code pkgA.CartSteps (new)} for a class to create. */
    private static List<String> describe(List<JavaStepTarget> targets) {
        return targets.stream()
                .map(target -> (target.packageName().isEmpty() ? "" : target.packageName() + ".")
                        + target.className()
                        + (target instanceof JavaStepTarget.NewClass ? " (new)" : ""))
                .toList();
    }
}
