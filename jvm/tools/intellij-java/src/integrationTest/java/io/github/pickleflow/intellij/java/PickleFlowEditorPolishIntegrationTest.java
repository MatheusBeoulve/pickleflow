package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProviders;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.java.JavaLanguage;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.intellij.gherkin.api.GherkinHook;
import io.github.pickleflow.intellij.gherkin.api.GherkinIcons;

import java.util.ArrayList;
import java.util.List;

/**
 * What a person sees of the glue in the editor: what a created step does until written, the gutter icons of each kind
 * of glue with their titles and counts, the hovers of columns and wrapped scenarios, and the unused converters.
 */
public class PickleFlowEditorPolishIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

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

    // ---- a created step ----

    public void testACreatedStepIsPendingUntilWritten() {
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public class PendingException extends RuntimeException {}
                """);
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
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
                import io.github.pickleflow.glue.annotation.api.*;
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
            if (provider instanceof GlueLineMarkerProvider glue) {
                names.add(glue.getName());
            }
        }
        assertEquals(List.of(
                "Feature steps of a step definition",
                "Feature values of a parameter type or converter",
                "Feature tags of a tag type or policy",
                "Features, rules and scenarios a hook wraps",
                "Features, rules and scenarios a configurer configures"), names);
    }

    public void testAGlueGutterLeadsIntoFeaturesWithAnIconTitleAndCount() {
        myFixture.addFileToProject("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add ABC-1234 to the cart
                  Scenario: Again
                    Given I add XYZ-9876 to the cart
                """);
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                    public String sku(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void <caret>add(String sku) {}
                }
                """);

        GutterMark stepsGutter = gutterAtCaret();
        LineMarkerInfo<?> steps = markerOf(stepsGutter);
        assertSame("it leads into features", GherkinIcons.FEATURE, steps.getIcon());
        assertEquals("2 feature steps", steps.getLineMarkerTooltip());
        assertEquals("Feature Steps Matching add", TargetPopups.ofGutter(stepsGutter, myFixture.getEditor()).title());

        myFixture.getEditor().getCaretModel().moveToOffset(
                myFixture.getEditor().getDocument().getText().indexOf("sku(String") + 1);
        GutterMark converterGutter = gutterAtCaret();
        LineMarkerInfo<?> converter = markerOf(converterGutter);
        assertEquals("2 feature steps", converter.getLineMarkerTooltip());
        assertEquals("Feature Values Converted by sku",
                TargetPopups.ofGutter(converterGutter, myFixture.getEditor()).title());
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
        String doc = HoverDocs.at(myFixture, feature.getText().indexOf("| item") + 2).text();

        assertTrue(doc, doc.contains("Examples column") && doc.contains("Values:\nbook, pen\n"));
    }

    public void testAScenariosHoverListsTheHooksWrappingIt() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    @Where("@db")
                    public void inTransaction(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario", order = -1)
                    public void timed(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        myFixture.configureByText("shop.feature", """
                Feature: Shop
                  @db
                  Scen<caret>ario: Pay
                    Given ok
                """);

        HoverDocs hover = HoverDocs.at(myFixture, myFixture.getCaretOffset());

        assertTrue(hover.text(), hover.text().contains("Wrapped by:\nHooks.timed\nHooks.inTransaction\n"));
        assertEquals("a hook leads to its method's documentation", "timed(Execution)",
                hover.follow("Hooks.timed").title());
    }

    public void testHooksOfOneOrderAreListedAsARunWrapsWithThem() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    public void timed(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario")
                    public void audit(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario", order = -1)
                    public void outermost(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        myFixture.addClass("""
                package app;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Early {
                    @Around(scope = "scenario")
                    public void zeta(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        myFixture.configureByText("shop.feature", """
                Feature: Shop
                  Scen<caret>ario: Pay
                    Given ok
                """);

        String hover = HoverDocs.at(myFixture, myFixture.getCaretOffset()).text();

        assertTrue("by order, then by class name, then by method name, as a run wraps: " + hover,
                hover.contains("Wrapped by:\nHooks.outermost\nEarly.zeta\nHooks.audit\nHooks.timed\n"));
    }

    public void testAHoverListsTheConfigurersOfANodeBeforeItsHooks() {
        PickleFlowApiStubs.addConfigurers(myFixture);
        for (String name : List.of("WebConfigurer", "DbConfigurer", "SeedConfigurer", "QueryConfigurer",
                "AuditConfigurer", "Hidden")) {
            myFixture.addClass("""
                    package demo;
                    public class %s implements io.github.pickleflow.platform.api.Configurer {
                        %s
                    }
                    """.formatted(name, name.equals("Hidden") ? "private Hidden() {}" : ""));
        }
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @ConfiguredBy(WebConfigurer.class)
                public @interface Web {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @ConfiguredBy(value = DbConfigurer.class, order = 1)
                @ConfiguredBy(Hidden.class)
                public @interface Db {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.Where;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @Where("@Db")
                @ConfiguredBy(SeedConfigurer.class)
                public @interface Seeded {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @ConfiguredBy(value = AuditConfigurer.class, order = 2)
                public @interface Audited {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.Where;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Where("@Db")
                @ConfiguredBy(QueryConfigurer.class)
                public class StoredScenarios {
                    @Audited
                    public void audited() {}
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    public void timed(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        PsiFile feature = myFixture.configureByText("shop.feature", """
                @Web
                Feature: Shop

                  @Db @Seeded
                  Scenario: Pay
                    Given ok

                  @Seeded
                  Scenario: Browse
                    Given ok

                  Scenario Outline: Refund <x>
                    Given ok

                    @Db
                    Examples:
                      | x |
                      | 1 |
                """);
        String text = feature.getText();

        assertTrue("a feature's own tag configures it, and no hook wraps it",
                hover(text.indexOf("Feature:")).contains("Wrapped by:\nWebConfigurer\n"));
        assertTrue("configurers by order, a tag's before a query's at one order, then hooks",
                hover(text.indexOf("Scenario: Pay")).contains(
                        "Wrapped by:\nSeedConfigurer\nQueryConfigurer\nDbConfigurer\nAuditConfigurer\nHooks.timed\n"));
        assertTrue("a tag's filter, and a query's, leave out what they do not select; an inherited tag configures none",
                hover(text.indexOf("Scenario: Browse")).contains("Wrapped by:\nHooks.timed\n"));
        assertTrue("an Examples' tags are its rows' own",
                hover(text.indexOf("Scenario Outline")).contains(
                        "Wrapped by:\nQueryConfigurer\nDbConfigurer\nAuditConfigurer\nHooks.timed\n"));
        assertEquals("a configurer leads to its class's documentation", "DbConfigurer",
                HoverDocs.at(myFixture, text.indexOf("Scenario: Pay")).follow("DbConfigurer").title());
    }

    private String hover(int offset) {
        return HoverDocs.at(myFixture, offset).text();
    }

    // ---- what hooks wrap, worked out once ----

    public void testWhatAHookWrapsIsWorkedOutOncePerAnalysis() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    public void timed(io.github.pickleflow.platform.api.Execution run) {}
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
                import io.github.pickleflow.glue.annotation.api.*;
                import io.github.pickleflow.gherkin.model.DataTable;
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

    private GutterMark gutterAtCaret() {
        for (GutterMark gutter : myFixture.findGuttersAtCaret()) {
            if (gutter instanceof LineMarkerInfo.LineMarkerGutterIconRenderer<?>) {
                return gutter;
            }
        }
        throw new AssertionError("no gutter mark at the caret");
    }

    private static LineMarkerInfo<?> markerOf(GutterMark gutter) {
        return ((LineMarkerInfo.LineMarkerGutterIconRenderer<?>) gutter).getLineMarkerInfo();
    }
}
