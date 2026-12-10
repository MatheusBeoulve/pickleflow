package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProviders;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.navigation.NavigationGutterIconRenderer;
import com.intellij.icons.AllIcons;
import com.intellij.lang.java.JavaLanguage;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinDocumentationProvider;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.editor.intellij.gherkin.api.GherkinIcons;
import io.pickleflow.gherkin.syntax.StepSnippets;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * What a person sees of the glue in the editor: what a created step does until written, the gutter icons of each kind
 * of glue with their titles and counts, the hovers of columns and wrapped scenarios, and the unused converters.
 */
public class PickleFlowEditorPolishIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
    }

    // ---- a created step ----

    public void testACreatedStepIsPendingUntilWritten() {
        myFixture.addClass("""
                package io.pickleflow.platform.api;
                public class PendingException extends RuntimeException {}
                """);
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("an empty cart")
                    public void anEmptyCart() {}
                }
                """);

        createStep(glue, "When the shopper pays");

        assertTrue("the runtime reports the step as pending, not passed: " + glue.getText(),
                glue.getText().contains("throw new PendingException();"));
    }

    public void testACreatedStepFailsUntilWrittenWithoutTheRuntime() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("an empty cart")
                    public void anEmptyCart() {}
                }
                """);

        createStep(glue, "When the shopper pays");

        assertTrue("it fails, not passes: " + glue.getText(),
                glue.getText().contains("throw new UnsupportedOperationException(\"Step not written yet\");"));
    }

    private void createStep(PsiClass glue, String step) {
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                    %s
                """.formatted(step));
        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature);
        StepSnippets.Skeleton skeleton = analysis.language()
                .stepSnippetAt(analysis.tree(), feature.getText().indexOf(step) + 6)
                .orElseThrow();
        List<JavaStepTarget> targets = JavaStepTargets.of(feature);
        assertNotNull(JavaStepCreator.createStepMethod(getProject(), skeleton, targets.get(0)));
        assertTrue(glue.getText().contains("public void "));
    }

    // ---- gutter icons ----

    public void testEachKindOfGlueHasItsOwnGutterSwitch() {
        List<String> names = new ArrayList<>();
        for (var provider : LineMarkerProviders.getInstance().allForLanguage(JavaLanguage.INSTANCE)) {
            if (provider instanceof JavaGlueLineMarkerProvider glue) {
                names.add(glue.getName());
            }
        }
        assertEquals(List.of(
                "Feature steps of a step definition",
                "Feature values, tables and DocStrings of a converter",
                "Feature tags of a tag type or policy",
                "Features, rules and scenarios a hook wraps"), names);
    }

    public void testAGlueGutterLeadsIntoFeaturesWithAnIconTitleAndCount() throws ReflectiveOperationException {
        myFixture.addFileToProject("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add ABC-1234 to the cart
                  Scenario: Again
                    Given I add XYZ-9876 to the cart
                """);
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                    public String sku(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void <caret>add(String sku) {}
                }
                """);

        LineMarkerInfo<?> steps = markerAtCaret();
        assertSame("it leads into features", GherkinIcons.FEATURE, steps.getIcon());
        assertEquals("2 feature steps", steps.getLineMarkerTooltip());
        assertEquals("Feature Steps Matching add", popupTitle(steps));

        myFixture.getEditor().getCaretModel().moveToOffset(
                myFixture.getEditor().getDocument().getText().indexOf("sku(String") + 1);
        LineMarkerInfo<?> converter = markerAtCaret();
        assertEquals("2 feature steps converted", converter.getLineMarkerTooltip());
        assertEquals("Feature Steps Converted by sku", popupTitle(converter));
    }

    public void testAHookGutterInAFeatureLooksLikeAHook() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    public void timed() {}
                }
                """);
        myFixture.configureByText("shop.feature", """
                Feature: Shop
                  Scen<caret>ario: Pay
                    Given ok
                """);

        List<GutterMark> gutters = myFixture.findGuttersAtCaret();
        assertEquals(1, gutters.size());
        assertSame("around advice, as a hook is", AllIcons.Nodes.Aspect, gutters.get(0).getIcon());
        assertEquals("Wrapped by Hooks.timed", gutters.get(0).getTooltipText());
    }

    // ---- hovers ----

    public void testAnExamplesColumnsHoverShowsItsValues() {
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario Outline: Pay
                    Given <item>

                    Examples:
                      | item |
                      | book |
                      | pen  |
                """);
        PsiElement column = feature.findElementAt(feature.getText().indexOf("| item") + 2);
        assertNotNull(column);

        String doc = new ExtendedGherkinDocumentationProvider().generateDoc(column, column);

        assertNotNull(doc);
        assertTrue(doc, doc.contains("Examples column") && doc.contains("book") && doc.contains("pen"));
    }

    public void testAScenariosHoverListsTheHooksWrappingIt() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    @Where("@db")
                    public void inTransaction() {}
                    @Around(scope = "scenario", order = -1)
                    public void timed() {}
                }
                """);
        PsiFile feature = myFixture.configureByText("shop.feature", """
                Feature: Shop
                  @db
                  Scen<caret>ario: Pay
                    Given ok
                """);
        ExtendedGherkinDocumentationProvider docs = new ExtendedGherkinDocumentationProvider();
        int offset = myFixture.getCaretOffset();
        PsiElement header = docs.getCustomDocumentationElement(myFixture.getEditor(), feature,
                feature.findElementAt(offset), offset);
        assertNotNull(header);

        String doc = docs.generateDoc(header, feature.findElementAt(offset));

        assertNotNull(doc);
        assertTrue(doc, doc.contains("Wrapped by:"));
        assertTrue("outermost first: " + doc, doc.indexOf("Hooks.timed") < doc.indexOf("Hooks.inTransaction"));
    }

    // ---- what hooks wrap, worked out once ----

    public void testWhatAHookWrapsIsWorkedOutOncePerAnalysis() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    public void timed() {}
                }
                """);
        PsiFile feature = myFixture.configureByText("shop.feature", """
                Feature: Shop
                  Scenario: Pay
                    Given ok
                  Scenario: Browse
                    Given ok
                """);
        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature);
        GherkinHook hook = analysis.glue().hooks().get(0);

        assertEquals(2, analysis.hooks().wrapped(hook).size());
        assertSame("kept with the analysis", analysis.hooks().wrapped(hook), analysis.hooks().wrapped(hook));
    }

    // ---- unused converters ----

    public void testATableOrDocStringConverterNoFeatureUsesIsReported() {
        myFixture.enableInspections(new UnusedConverterInspection());
        myFixture.addFileToProject("order.feature", """
                Feature: Orders
                  Scenario: Submit
                    When the shopper submits the order:
                      \"""json
                      {}
                      \"""
                """);
        myFixture.configureByText("OrderSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                import io.pickleflow.gherkin.model.DataTable;
                import java.lang.reflect.Type;
                public class OrderSteps {
                    public record Order(String sku) {}
                    public record Customer(String name) {}
                    @DocStringType({"json"})
                    public Order fromJson(String body) { return null; }
                    @DataTableType
                    public Customer customer(DataTable table) { return null; }
                    @DefaultConverter
                    public Object convert(Object from, Type to) { return null; }
                    @When("the shopper submits the order:")
                    public void submit(Order order) {}
                    @Given("this customer:")
                    public void known(Customer customer) {}
                }
                """);

        List<String> unused = myFixture.doHighlighting().stream()
                .filter(info -> PickleFlowJavaBundle.message("inspection.unused.converter.problem")
                        .equals(info.getDescription()))
                .map(HighlightInfo::getText)
                .toList();
        assertEquals("the default converter, which converts values too, is not told of", List.of("customer"), unused);
    }

    // ---- helpers ----

    private LineMarkerInfo<?> markerAtCaret() {
        for (GutterMark gutter : myFixture.findGuttersAtCaret()) {
            if (gutter instanceof LineMarkerInfo.LineMarkerGutterIconRenderer<?> renderer) {
                return renderer.getLineMarkerInfo();
            }
        }
        throw new AssertionError("no gutter mark at the caret");
    }

    private static String popupTitle(LineMarkerInfo<?> info) throws ReflectiveOperationException {
        Field title = NavigationGutterIconRenderer.class.getDeclaredField("myPopupTitle");
        title.setAccessible(true);
        return (String) title.get(info.getNavigationHandler());
    }
}
