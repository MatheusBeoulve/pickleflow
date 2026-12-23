package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Document;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.rules.FeaturePaths;

import java.util.List;

/**
 * What {@link JavaPsiGlueContributor} contributes from live Java PSI, and when it rescans it.
 */
public class JavaPsiGlueIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private final JavaPsiGlueContributor contributor = new JavaPsiGlueContributor();

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CartGlue {
                    @Given("an empty cart")
                    public void empty() {}
                }
                """);
    }

    public void testAFeaturePackageIsNamedAsTheBuildNamesIt() {
        PsiFile keyword = myFixture.addFileToProject("new/orders.feature", "Feature: Orders\n");
        PsiFile dashed = myFixture.addFileToProject("-drafts/2026/notes.feature", "Feature: Notes\n");
        PsiFile root = myFixture.addFileToProject("root.feature", "Feature: Root\n");

        assertEquals(FeaturePaths.packageOf("new/orders.feature"),
                JavaPsiGlueContributor.resolveFeaturePackage(getProject(), keyword));
        assertEquals("new_", JavaPsiGlueContributor.resolveFeaturePackage(getProject(), keyword));
        assertEquals(FeaturePaths.packageOf("-drafts/2026/notes.feature"),
                JavaPsiGlueContributor.resolveFeaturePackage(getProject(), dashed));
        assertEquals("", JavaPsiGlueContributor.resolveFeaturePackage(getProject(), root));
    }

    public void testTypingInAFeatureKeepsTheGlue() {
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Fill
                    Given an empty cart
                """);
        GherkinGlueSnapshot before = contributor.contribute(getProject(), feature);
        long tracked = contributor.modificationTracker(getProject()).getModificationCount();

        Document document = myFixture.getEditor().getDocument();
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            document.insertString(document.getTextLength(), "    Then the cart is empty\n");
            PsiDocumentManager.getInstance(getProject()).commitDocument(document);
        });

        assertEquals(tracked, contributor.modificationTracker(getProject()).getModificationCount());
        assertSame(before, contributor.contribute(getProject(), feature));
    }

    public void testEditingJavaRescansTheGlue() {
        PsiFile feature = myFixture.configureByText("cart.feature", "Feature: Cart\n");
        GherkinGlueSnapshot before = contributor.contribute(getProject(), feature);
        assertEquals(List.of("an empty cart"), patterns(before));

        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class FullCartGlue {
                    @Given("a full cart")
                    public void full() {}
                }
                """);
        GherkinGlueSnapshot after = contributor.contribute(getProject(), feature);

        assertNotSame(before, after);
        assertEquals(List.of("a full cart", "an empty cart"), patterns(after));
    }

    public void testAnUnresolvedConstantIsNoStepPattern() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class ConstantGlue {
                    @When(MISSING)
                    public void missing() {}
                }
                """);
        PsiFile feature = myFixture.configureByText("cart.feature", "Feature: Cart\n");

        assertEquals("not a step whose pattern is the name 'MISSING'",
                List.of("an empty cart"), patterns(contributor.contribute(getProject(), feature)));
    }

    public void testOverloadsKeepTheirStepIdsAcrossRescans() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.model.*;
                import io.github.pickleflow.glue.annotation.api.*;
                public class PayloadGlue {
                    @Given("a document:")
                    public void receive(DocString document) {}
                    @Given("a table:")
                    public void receive(DataTable table) {}
                }
                """);
        PsiFile feature = myFixture.configureByText("payload.feature", "Feature: Payloads\n");

        assertOverloadIds(contributor.contribute(getProject(), feature));

        myFixture.addClass("""
                package demo;
                public class Unrelated {}
                """);
        assertOverloadIds(contributor.contribute(getProject(), feature));
    }

    public void testARequiredMetaTagIsReadAndEnforced() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.gherkin.model.tag.*;
                @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, required = MetaTarget.FEATURE)
                public @interface Owner {}
                """);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  @Owner
                  Scenario: Fill
                    Given an empty cart
                """);

        TagType owner = contributor.contribute(getProject(), feature).vocabulary().tagTypes().stream()
                .filter(type -> type.name().equals("Owner"))
                .findFirst()
                .orElseThrow();
        assertEquals(List.of(MetaTarget.FEATURE), owner.required());
        assertTrue("a scenario's tag does not reach its feature", myFixture.doHighlighting().stream()
                .anyMatch(info -> HighlightSeverity.ERROR.equals(info.getSeverity())
                        && "@Owner is required on every feature".equals(info.getDescription())));
    }

    private static void assertOverloadIds(GherkinGlueSnapshot snapshot) {
        assertEquals("demo.PayloadGlue#receive", idOf(snapshot, "a table:"));
        assertEquals("demo.PayloadGlue#receive#2", idOf(snapshot, "a document:"));
        PsiElement target = snapshot.stepResolver().apply("demo.PayloadGlue#receive");
        assertTrue(target instanceof PsiMethod);
        assertEquals("io.github.pickleflow.gherkin.model.DataTable",
                ((PsiMethod) target).getParameterList().getParameters()[0].getType().getCanonicalText());
    }

    private static String idOf(GherkinGlueSnapshot snapshot, String pattern) {
        return snapshot.vocabulary().stepTypes().stream()
                .filter(step -> step.pattern().equals(pattern))
                .map(StepType::id)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no step '" + pattern + "'"));
    }

    private static List<String> patterns(GherkinGlueSnapshot snapshot) {
        return snapshot.vocabulary().stepTypes().stream().map(StepType::pattern).sorted().toList();
    }
}
