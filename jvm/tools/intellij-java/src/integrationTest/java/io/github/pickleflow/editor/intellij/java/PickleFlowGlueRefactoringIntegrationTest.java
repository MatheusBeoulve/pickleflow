package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

import java.util.Collection;
import java.util.List;

/**
 * Renaming glue renames what features write of it, through the feature files' references: a {@code @Meta} type's
 * tags, unless its name is explicit, and an attribute's name in its tags; a step definition's steps stay as they are.
 * Its usages are found the same way, and only glue's.
 */
public class PickleFlowGlueRefactoringIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PickleFlowApiStubs.add(myFixture);
    }

    public void testRenamingAMetaTypeRenamesItsTagsInEveryFeature() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Legacy {}
                """);
        PsiFile first = myFixture.addFileToProject("first.feature", """
                # extended: true
                @Legacy
                Feature: First
                  @Legacy
                  Scenario: One
                    Given ok
                """);
        PsiFile second = myFixture.addFileToProject("second.feature", """
                # extended: true
                @Legacy
                Feature: Second
                """);

        myFixture.renameElement(tag, "Modern");

        assertEquals("""
                # extended: true
                @Modern
                Feature: First
                  @Modern
                  Scenario: One
                    Given ok
                """, first.getText());
        assertEquals("""
                # extended: true
                @Modern
                Feature: Second
                """, second.getText());
    }

    public void testRenamingAMetaTypeWithAnExplicitNameLeavesItsTags() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta("smoke")
                public @interface SmokeTag {}
                """);
        PsiFile feature = myFixture.addFileToProject("smoke.feature", """
                # extended: true
                @smoke
                Feature: Smoke
                """);
        assertEquals("the tag refers to the type", 1, ReferencesSearch.search(tag).findAll().size());

        myFixture.renameElement(tag, "QuickTag");

        assertEquals("""
                # extended: true
                @smoke
                Feature: Smoke
                """, feature.getText());
    }

    public void testRenamingAnAttributeRenamesItInTags() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.gherkin.model.tag.*;
                @Meta(targets = MetaTarget.SCENARIO)
                public @interface Retry {
                    int max();
                }
                """);
        PsiFile feature = myFixture.addFileToProject("retry.feature", """
                # extended: true
                Feature: Retry
                  @Retry(max = 3)
                  Scenario: Flaky
                    Given ok
                """);

        myFixture.renameElement(tag.findMethodsByName("max", false)[0], "attempts");

        assertEquals("""
                # extended: true
                Feature: Retry
                  @Retry(attempts = 3)
                  Scenario: Flaky
                    Given ok
                """, feature.getText());
    }

    public void testAnAttributeLeadsToItsDeclarationWhichFindsItAsAUsage() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.gherkin.model.tag.*;
                @Meta(targets = MetaTarget.SCENARIO)
                public @interface Retry {
                    int max();
                }
                """);
        myFixture.configureByText("retry.feature", """
                # extended: true
                Feature: Retry
                  @Retry(m<caret>ax = 3)
                  Scenario: Flaky
                    Given ok
                """);
        PsiMethod max = tag.findMethodsByName("max", false)[0];

        PsiReference reference = myFixture.getFile().findReferenceAt(myFixture.getCaretOffset());
        assertNotNull(reference);
        assertEquals(max, reference.resolve());
        Collection<PsiReference> usages = ReferencesSearch.search(max).findAll();
        assertEquals(1, usages.size());
        assertEquals("max", usages.iterator().next().getCanonicalText());
    }

    public void testRenamingAStepDefinitionLeavesItsSteps() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("an empty cart")
                    public void emptyCart() {}
                }
                """);
        PsiFile feature = myFixture.addFileToProject("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                """);
        PsiMethod step = glue.findMethodsByName("emptyCart", false)[0];
        assertEquals(1, ReferencesSearch.search(step).findAll().size());

        myFixture.renameElement(step, "anEmptyCart");

        assertEquals("anEmptyCart", step.getName());
        assertEquals("""
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                """, feature.getText());
    }

    public void testUsagesOfCodeThatIsNoGlueAreNotLookedForInFeatures() {
        PsiClass helper = myFixture.addClass("""
                package demo;
                public class Prices {
                    public int total() { return 0; }
                }
                """);
        myFixture.addFileToProject("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given total
                """);

        List<PsiElement> found = ReferencesSearch.search(helper.getMethods()[0]).findAll().stream()
                .map(PsiReference::getElement)
                .toList();

        assertEquals(List.of(), found);
    }
}
