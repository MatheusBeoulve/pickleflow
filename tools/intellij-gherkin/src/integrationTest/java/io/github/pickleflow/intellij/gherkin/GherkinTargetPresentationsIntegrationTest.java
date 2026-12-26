package io.github.pickleflow.intellij.gherkin;

import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.intellij.gherkin.api.GherkinTargetPresentations;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinPsi;

/** A feature-file element as a row of a target popup: its line, and its file and line number. */
@SuppressWarnings("UnstableApiUsage")
public class GherkinTargetPresentationsIntegrationTest extends BasePlatformTestCase {

    private static final String FEATURE = """
            Feature: Cart

              Rule: Quantities

                @smoke
                Scenario Outline: Add item
                  Given <count> items

                  Examples:
                    | count |
                    | 3     |
            """;

    public void testAStep() {
        assertRow(node(file(), NodeKind.STEP, "Given <count> items"), "Given <count> items", "cart.feature:7");
    }

    public void testATag() {
        assertRow(node(file(), NodeKind.TAG, "@smoke"), "@smoke", "cart.feature:5");
    }

    public void testAScenario() {
        assertRow(node(file(), NodeKind.SCENARIO, "@smoke"), "Scenario Outline: Add item", "cart.feature:6");
    }

    public void testAnExamplesValue() {
        PsiElement cell = file().findElementAt(FEATURE.indexOf("3"));
        assertNotNull(cell);
        assertRow(cell, "3", "cart.feature:11");
    }

    private PsiFile file() {
        return myFixture.configureByText("cart.feature", FEATURE);
    }

    private static PsiElement node(PsiFile file, NodeKind kind, String startsWith) {
        PsiElement element = ExtendedGherkinPsi.element(file, kind, FEATURE.indexOf(startsWith));
        assertNotNull("No " + kind + " at " + startsWith, element);
        return element;
    }

    private static void assertRow(PsiElement element, String text, String location) {
        TargetPresentation row = GherkinTargetPresentations.of(element);
        assertEquals(text, row.getPresentableText());
        assertNull(row.getContainerText());
        assertNull(row.getIcon());
        assertEquals(location, row.getLocationText());
        assertNotNull(row.getLocationIcon());
    }
}
