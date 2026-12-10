package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.daemon.GutterIconNavigationHandler;
import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.navigation.NavigationItem;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.UiInterceptors;
import com.intellij.util.ui.UIUtil;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinDocumentationProvider;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;
import io.pickleflow.gherkin.syntax.StepSnippets;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * End-to-end integration tests for Java glue adapters: implicit usage, step creation, reverse Find Usages &amp;
 * gutter navigation, feature usage counts, unused step definitions, Java annotation string highlighting/completion,
 * and cross-file {@code @Meta} rename.
 */
public class PickleFlowJavaEditorFeaturesIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
    }

    public void testImplicitUsageCoversStepsHooksConvertersAndMetaAnnotations() {
        PsiClass tagClass = myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Smoke {
                    int priority() default 1;
                }
                """);
        PsiClass glueClass = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class HooksAndSteps {
                    @Given("ready")
                    public void ready() {}
                    @Around(scope = "scenario")
                    public void wrap() {}
                    @ParameterType(value = "{money}", regexps = "\\\\d+")
                    public int money(String raw) { return Integer.parseInt(raw); }
                }
                """);

        JavaGlueImplicitUsageProvider provider = new JavaGlueImplicitUsageProvider();
        assertTrue(provider.isImplicitUsage(tagClass));
        assertTrue(provider.isImplicitUsage(tagClass.getMethods()[0]));
        assertTrue(provider.isImplicitUsage(glueClass));
        for (PsiMethod method : glueClass.getMethods()) {
            assertTrue("Expected implicit usage for " + method.getName(), provider.isImplicitUsage(method));
        }
    }

    public void testCreateStepDefinitionGeneratesMethodInExistingGlueClass() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("an empty cart")
                    public void anEmptyCart() {}
                }
                """);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Pay
                    Given an empty cart
                    When customer pays 42 for "book"
                """);

        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(feature);
        StepSnippets.Skeleton skeleton = analysis.language()
                .stepSnippetAt(analysis.tree(), feature.getText().indexOf("pays"))
                .orElseThrow();

        List<JavaStepTarget> targets = JavaStepTargets.of(feature);
        assertEquals("the glue class reaching the feature, then a new class in the feature's package: " + targets,
                List.of("demo.CartSteps", ".CartSteps"),
                targets.stream().map(target -> target.packageName() + "." + target.className()).toList());
        PsiMethod created = JavaStepCreator.createStepMethod(getProject(), skeleton, targets.get(0));
        assertNotNull(created);
        assertTrue(glue.getText().contains("@When(\"customer pays {int} for {string}\")"));
        assertTrue(glue.getText().contains("int arg1, String arg2"));
    }

    public void testAStepUnderAnotherKeywordWarnsAndItsFixMakesTheDefinitionMatchAnyKeyword() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.Given;
                import io.pickleflow.glue.annotation.api.Step;
                import io.pickleflow.gherkin.model.step.StepType;
                public class CartSteps {
                    @Given(value = "an empty cart", description = "Clears the cart")
                    public void anEmptyCart() {}
                    @Step(value = "the cart is shown", kind = StepType.Kind.WHEN)
                    public void shown() {}
                }
                """);
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Reuse
                    Then an empty cart
                    And the cart is shown
                """);

        List<HighlightInfo> warnings = myFixture.doHighlighting(HighlightSeverity.WARNING);
        assertEquals(List.of(
                        "Step 'an empty cart' is for Given steps, but is used as a Then step",
                        "Step 'the cart is shown' is for When steps, but is used as a Then step"),
                warnings.stream().map(HighlightInfo::getDescription).toList());
        assertTrue("a warning, not an error",
                myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                        .noneMatch(info -> HighlightSeverity.ERROR.equals(info.getSeverity())));

        myFixture.getEditor().getCaretModel().moveToOffset(warnings.get(0).getStartOffset());
        myFixture.launchAction(myFixture.findSingleIntention("Change @Given to @Step to match steps under any keyword"));
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("the cart is shown"));
        myFixture.launchAction(
                myFixture.findSingleIntention("Remove kind = WHEN from @Step to match steps under any keyword"));

        String fixed = glue.getContainingFile().getText();
        assertTrue(fixed, fixed.contains("@Step(value = \"an empty cart\", description = \"Clears the cart\")"));
        assertTrue(fixed, fixed.contains("@Step(value = \"the cart is shown\")"));
        assertFalse("the import of @Given, no longer used, is gone: " + fixed,
                fixed.contains("import io.pickleflow.glue.annotation.api.Given;"));
        assertTrue("no warning once both match any keyword",
                myFixture.doHighlighting(HighlightSeverity.WARNING).isEmpty());
    }

    public void testAValueItsParameterTypeRejectsIsToldOfFixedAndDocumented() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", description = "a stock keeping unit")
                    public String sku(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void add(String sku) {}
                }
                """);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add ab-12 to the cart
                """);

        List<HighlightInfo> warnings = myFixture.doHighlighting(HighlightSeverity.WARNING);
        assertEquals(List.of("'ab-12' is not a {sku} (a stock keeping unit): expected text matching "
                        + "[A-Z]{3}-\\d{4}, such as AAA-1111"),
                warnings.stream().map(HighlightInfo::getDescription).toList());
        assertEquals("ab-12", feature.getText().substring(warnings.get(0).getStartOffset(),
                warnings.get(0).getEndOffset()));

        myFixture.getEditor().getCaretModel().moveToOffset(warnings.get(0).getStartOffset());
        assertTrue("a step nearly matching one may still be meant as a new step",
                myFixture.getAvailableIntentions().stream()
                        .anyMatch(intention -> intention.getText().startsWith("Create step definition 'I add")));
        myFixture.launchAction(myFixture.findSingleIntention("Replace 'ab-12' with a sample {sku}: AAA-1111"));
        assertTrue(myFixture.getEditor().getDocument().getText().contains("Given I add AAA-1111 to the cart"));
        assertTrue(myFixture.doHighlighting(HighlightSeverity.WARNING).isEmpty());

        int value = myFixture.getFile().getText().indexOf("AAA-1111") + 2;
        PsiElement leaf = myFixture.getFile().findElementAt(value);
        ExtendedGherkinDocumentationProvider docs = new ExtendedGherkinDocumentationProvider();
        PsiElement part = docs.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), leaf, value);
        assertNotNull("the value under the caret has documentation of its own", part);
        assertEquals("the documentation popup titles the value by its text", "AAA-1111",
                ((NavigationItem) part).getPresentation().getPresentableText());
        String doc = docs.generateDoc(part, leaf);
        assertNotNull(doc);
        assertTrue(doc, doc.contains("a stock keeping unit") && doc.contains("Matches [A-Z]{3}-\\d{4}"));
    }

    public void testAParameterTypesExampleIsCheckedAndShownToTheFeature() {
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", example = "tea")
                    public String sku(String raw) { return raw; }
                    @ParameterType(value = "{code}", regexps = "[a-z]+", example = "mug")
                    public String code(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void add(String sku) {}
                }
                """);
        List<String> errors = myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .filter(info -> HighlightSeverity.ERROR.equals(info.getSeverity()))
                .map(HighlightInfo::getDescription)
                .filter(description -> description.startsWith("The example")).toList();
        assertEquals("only the example its regexps do not match",
                List.of("The example 'tea' of parameter type {sku} matches none of its regexps"), errors);

        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add tea to the cart
                """);
        assertEquals("the type still serves its steps, its example left out",
                List.of("'tea' is not a {sku}: expected text matching [A-Z]{3}-\\d{4}, such as AAA-1111"),
                myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                        .map(HighlightInfo::getDescription).toList());
    }

    public void testADefinitionMatchingAsWrittenButOutOfReachExplainsTheStepBeforeANearMiss() {
        myFixture.addClass("""
                package shop;
                import io.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class ShopSteps {
                    @Given("I add {word} to the cart")
                    public void add(String item) {}
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                    public String sku(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void add(String sku) {}
                }
                """);
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add tea to the cart
                """);

        List<String> warnings = myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                .map(HighlightInfo::getDescription).toList();
        assertEquals(warnings.toString(), 1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).startsWith(
                "A step definition matches, but does not reach this feature: ShopSteps.add is PACKAGE glue"));
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("tea"));
        assertTrue(myFixture.getAvailableIntentions().stream()
                .anyMatch(intention -> intention.getText().startsWith("Set @Glue(visibility = ")));
    }

    public void testReverseFindUsagesFromJavaMethodAndMetaTagToFeatureFile() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Smoke {}
                """);
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class NavSteps {
                    @Given("system is ready")
                    public void ready() {}
                }
                """);
        myFixture.configureByText("nav.feature", """
                # extended: true
                @Smoke
                Feature: Navigation
                  Scenario: Boot
                    Given system is ready
                """);

        Collection<PsiReference> stepRefs = ReferencesSearch.search(glue.getMethods()[0]).findAll();
        assertFalse("Expected Find Usages on step method to find feature usage", stepRefs.isEmpty());

        Collection<PsiReference> tagRefs = ReferencesSearch.search(tag).findAll();
        assertFalse("Expected Find Usages on @Meta tag to find feature usage", tagRefs.isEmpty());
    }

    public void testStepGutterPopupNamesTheFeatureAndScenarioOfEachTarget() {
        myFixture.addFileToProject("checkout.feature", """
                # extended: true
                Feature: Checkout
                  Scenario: Pay by card
                    Given the cart is ready
                """);
        myFixture.addFileToProject("returns.feature", """
                # extended: true
                Feature: Returns
                  Rule: Refunds
                    Scenario: Refund to card
                      Given the cart is ready
                        | item |
                        | book |
                """);
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("the cart is ready")
                    public void <caret>cartIsReady() {}
                }
                """);

        List<String> rows = gutterPopupRows();
        assertEquals(List.of(
                "Given the cart is ready (Checkout › Pay by card · checkout.feature) | light_idea_test_case",
                "Given the cart is ready (Returns › Refunds › Refund to card · returns.feature) | light_idea_test_case"), rows);
    }

    public void testMetaGutterPopupNamesTheFeatureAndScenarioOfEachTag() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Smoke {}
                """);
        myFixture.addFileToProject("boot.feature", """
                # extended: true
                @Smoke
                Feature: Boot
                  @Smoke
                  Scenario: Cold start
                    Given ok
                """);
        myFixture.configureByText("Smoke.java", """
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface <caret>Smoke {}
                """);

        List<String> rows = gutterPopupRows();
        assertEquals(List.of(
                "@Smoke (Boot · boot.feature) | light_idea_test_case",
                "@Smoke (Boot › Cold start · boot.feature) | light_idea_test_case"), rows);
    }

    /**
     * Clicks the caret's gutter icon as the IDE does, intercepts the target popup the platform opens, and returns
     * each row as the popup's own cell renderer draws it: every text fragment of the row, joined by {@code " | "}.
     */
    private List<String> gutterPopupRows() {
        List<GutterMark> gutters = myFixture.findGuttersAtCaret();
        LineMarkerInfo<?> info = gutters.stream()
                .filter(LineMarkerInfo.LineMarkerGutterIconRenderer.class::isInstance)
                .map(g -> ((LineMarkerInfo.LineMarkerGutterIconRenderer<?>) g).getLineMarkerInfo())
                .findFirst()
                .orElseThrow(() -> new AssertionError("No line marker gutter at caret: " + gutters));

        List<JBPopup> shown = new ArrayList<>();
        UiInterceptors.register(new UiInterceptors.UiInterceptor<>(JBPopup.class) {
            @Override
            protected void doIntercept(@NotNull JBPopup popup) {
                shown.add(popup);
            }
        });
        JComponent editor = myFixture.getEditor().getContentComponent();
        MouseEvent click = new MouseEvent(editor, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, 0, 0, 1,
                false, MouseEvent.BUTTON1);
        @SuppressWarnings("unchecked")
        GutterIconNavigationHandler<PsiElement> handler =
                (GutterIconNavigationHandler<PsiElement>) info.getNavigationHandler();
        assertNotNull("Gutter has no navigation handler", handler);
        handler.navigate(click, info.getElement());
        assertEquals("Expected the gutter click to open one target popup", 1, shown.size());

        JBPopup popup = shown.get(0);
        try {
            @SuppressWarnings("unchecked") // UIUtil.findComponentOfType takes raw Class<JList>
            JList<Object> list = UIUtil.findComponentOfType(popup.getContent(), JList.class);
            assertNotNull("Target popup has no list", list);
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < list.getModel().getSize(); i++) {
                Component row = list.getCellRenderer().getListCellRendererComponent(
                        list, list.getModel().getElementAt(i), i, false, false);
                rows.add(String.join(" | ", visibleTexts(row)));
            }
            rows.sort(null);
            return rows;
        } finally {
            Disposer.dispose(popup);
        }
    }

    private static List<String> visibleTexts(Component component) {
        List<String> texts = new ArrayList<>();
        collectTexts(component, texts);
        return texts;
    }

    private static void collectTexts(Component component, List<String> texts) {
        String text = null;
        if (component instanceof SimpleColoredComponent colored) {
            text = colored.getCharSequence(false).toString();
        } else if (component instanceof JLabel label) {
            text = label.getText();
        }
        if (text != null && !text.isBlank()) {
            texts.add(text.strip());
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectTexts(child, texts);
            }
        }
    }

    public void testJavaAnnotatorValidatesStepExpressionsAndWhereQueries() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Priority {
                    int value() default 1;
                }
                """);
        myFixture.configureByText("BadSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class BadSteps {
                    @Given("I have {missing}")
                    public void unknownType() {}

                    @Given("I have {int} items")
                    public void wrongCount() {}

                    @Where("@MissingTag")
                    @Then("ok")
                    public void badQuery() {}
                }
                """);

        List<HighlightInfo> highlights = myFixture.doHighlighting();
        assertTrue(highlights.stream().anyMatch(h -> HighlightSeverity.ERROR.equals(h.getSeverity())
                && h.getDescription() != null && h.getDescription().contains("Unknown parameter type")));
        assertTrue(highlights.stream().anyMatch(h -> HighlightSeverity.ERROR.equals(h.getSeverity())
                && h.getDescription() != null && h.getDescription().contains("Pattern captures 1 argument")));
        assertTrue(highlights.stream().anyMatch(h -> HighlightSeverity.WARNING.equals(h.getSeverity())
                && h.getDescription() != null && h.getDescription().contains("No @Meta annotation declares @MissingTag")));
    }

    public void testJavaAnnotatorAcceptsTrailingConvertedTableOrDocStringParameter() {
        myFixture.configureByText("ConvertingSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                import java.util.List;
                public class ConvertingSteps {
                    public record Item(String sku) {}
                    public record Payload(String body) {}

                    @DataTableType
                    public List<Item> items(io.pickleflow.gherkin.model.DataTable table) { return List.of(); }

                    @DocStringType("json")
                    public Payload json(String raw) { return new Payload(raw); }

                    @Given("the following catalog items:")
                    public void catalog(List<Item> items) {}

                    @When("submitting payload:")
                    public void submit(Payload payload) {}

                    @When("{int} copies of payload:")
                    public void copies(int count, Payload payload) {}

                    @When("the note is:")
                    public void note(String docString) {}
                }
                """);

        List<HighlightInfo> countErrors = myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .filter(h -> h.getDescription() != null && h.getDescription().contains("Pattern captures"))
                .toList();
        assertTrue("Expected no parameter count errors on steps taking a converted table or DocString, got "
                + countErrors, countErrors.isEmpty());
    }

    public void testATableStepCompletesWithTheHeaderOfTheRecordItConvertsTo() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                import io.pickleflow.gherkin.model.DataTable;
                import java.util.List;
                public class CustomerSteps {
                    public record Customer(String name, String email) {}

                    @DataTableType
                    public List<Customer> customers(DataTable table) { return List.of(); }

                    @DataTableType
                    public Customer customer(DataTable table) { return null; }

                    @Given("these customers")
                    public void these(List<Customer> customers) {}

                    @Given("that customer")
                    public void that(@Transpose Customer customer) {}
                }
                """);
        myFixture.configureByText("customers.feature", """
                Feature: Customers
                  Scenario: Known
                    Given these<caret>
                """);
        myFixture.completeBasic();
        assertEquals("""
                Feature: Customers
                  Scenario: Known
                    Given these customers
                      | name | email |
                      | name | email |
                """, myFixture.getEditor().getDocument().getText());

        myFixture.configureByText("customer.feature", """
                Feature: Customers
                  Scenario: Known
                    Given that<caret>
                """);
        myFixture.completeBasic();
        assertEquals("""
                Feature: Customers
                  Scenario: Known
                    Given that customer
                      | name  | value |
                      | email | value |
                """, myFixture.getEditor().getDocument().getText());
    }

    public void testStepPatternsHighlightOnlyWhatTheMatcherReadsAsParameters() {
        myFixture.configureByText("PatternSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                import io.pickleflow.gherkin.model.step.StepType;
                public class PatternSteps {
                    @Given("I have {int} book(s)/item(s)")
                    public void books(int count) {}

                    @Step(value = "^I pay (\\\\d+) in (?:EUR|USD)$", kind = StepType.Kind.WHEN,
                            patternKind = StepType.PatternKind.REGEX)
                    public void pay(int amount) {}
                }
                """);
        String text = myFixture.getEditor().getDocument().getText();
        List<String> highlighted = myFixture.doHighlighting().stream()
                .filter(h -> HighlightSeverity.INFORMATION.equals(h.getSeverity())
                        && h.forcedTextAttributesKey != null)
                .map(h -> text.substring(h.getStartOffset(), h.getEndOffset()))
                .toList();
        assertTrue("highlighted: " + highlighted, highlighted.contains("{int}"));
        assertTrue("highlighted: " + highlighted, highlighted.contains("(\\\\d+)"));
        assertFalse("highlighted: " + highlighted, highlighted.contains("(s)"));
        assertFalse("highlighted: " + highlighted, highlighted.contains("/"));
        assertFalse("highlighted: " + highlighted, highlighted.contains("(?:EUR|USD)"));
    }

    public void testJavaAnnotatorRejectsMoreThanOneParameterBeyondTheCaptures() {
        myFixture.configureByText("TooManySteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class TooManySteps {
                    @When("I have {int} items")
                    public void tooMany(int count, String first, String second) {}
                }
                """);

        List<HighlightInfo> errors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertTrue("Expected a parameter count error, got " + errors, errors.stream().anyMatch(h ->
                h.getDescription() != null && h.getDescription().contains("Pattern captures 1 argument")));
    }

    public void testJavaCompletionInsideStepExpressionAndWhereQuery() {
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Slow {}
                """);
        myFixture.configureByText("CompleteSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CompleteSteps {
                    @Given("I have {<caret>}")
                    public void items(int count) {}
                }
                """);
        LookupElement[] stepLookups = myFixture.completeBasic();
        assertNotNull(stepLookups);
        assertTrue(List.of(stepLookups).stream().anyMatch(el -> "{int}".equals(el.getLookupString())));

        myFixture.configureByText("QuerySteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class QuerySteps {
                    @Where("@S<caret>")
                    @Given("ready")
                    public void ready() {}
                }
                """);
        LookupElement[] queryLookups = myFixture.completeBasic();
        assertNotNull(queryLookups);
        assertTrue(List.of(queryLookups).stream().anyMatch(el -> "@Smoke".equals(el.getLookupString())));
        assertTrue(List.of(queryLookups).stream().anyMatch(el -> "@Slow".equals(el.getLookupString())));
    }

    public void testCrossFileMetaTagRenameUpdatesFeatureFiles() {
        PsiClass metaTag = myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface LegacyTag {}
                """);
        PsiFile feature = myFixture.addFileToProject("rename.feature", """
                # extended: true
                @LegacyTag
                Feature: Rename
                  Scenario: One
                    Given ok
                """);

        myFixture.renameElement(metaTag, "ModernTag");
        assertTrue(feature.getText().contains("@ModernTag"));
        assertFalse(feature.getText().contains("@LegacyTag"));
    }

    public void testAStepDefinitionNoFeatureUsesIsReportedWithSafeDelete() {
        myFixture.enableInspections(new UnusedStepDefinitionInspection());
        myFixture.addFileToProject("cart.feature", """
                # extended: true
                Feature: Cart
                  Scenario: Fill
                    Given the cart is ready
                """);
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("the cart is ready")
                    public void ready() {}
                    @When("the cart is emptied")
                    public void <caret>emptied() {}
                    @Around(scope = "scenario")
                    public void wrap() {}
                }
                """);

        List<String> unused = myFixture.doHighlighting().stream()
                .filter(info -> info.getDescription() != null
                        && info.getDescription().equals(
                        PickleFlowJavaBundle.message("inspection.unused.step.definition.problem")))
                .map(HighlightInfo::getText)
                .toList();
        assertEquals(List.of("emptied"), unused);
        assertTrue(myFixture.getAvailableIntentions().stream()
                .anyMatch(action -> action.getText().startsWith("Safe delete")));
    }

    public void testStepDefinitionsWithoutAnyFeatureFileAreNotReported() {
        myFixture.enableInspections(new UnusedStepDefinitionInspection());
        myFixture.configureByText("LibrarySteps.java", """
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class LibrarySteps {
                    @Given("the cart is ready")
                    public void ready() {}
                }
                """);

        assertTrue(myFixture.doHighlighting().stream().noneMatch(info -> info.getDescription() != null
                && info.getDescription().equals(
                PickleFlowJavaBundle.message("inspection.unused.step.definition.problem"))));
    }

    public void testCodeVisionCountsTheFeatureStepsAndTagsUsingGlue() {
        PsiClass tag = myFixture.addClass("""
                package demo;
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Smoke {}
                """);
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("the cart is ready")
                    public void ready() {}
                    @When("the cart is emptied")
                    public void emptied() {}
                    public void helper() {}
                }
                """);
        myFixture.addFileToProject("cart.feature", """
                # extended: true
                @Smoke
                Feature: Cart
                  Scenario: Fill
                    Given the cart is ready
                  Scenario: Refill
                    Given the cart is ready
                """);

        JavaGlueCodeVisionProvider provider = new JavaGlueCodeVisionProvider();
        PsiMethod ready = glue.findMethodsByName("ready", false)[0];
        PsiMethod emptied = glue.findMethodsByName("emptied", false)[0];
        PsiMethod helper = glue.findMethodsByName("helper", false)[0];
        assertTrue(provider.acceptsFile(glue.getContainingFile()));
        assertTrue(provider.acceptsElement(ready));
        assertTrue(provider.acceptsElement(tag));
        assertFalse(provider.acceptsElement(helper));
        assertFalse(provider.acceptsElement(glue));

        assertEquals("2 feature steps", provider.getHint(ready, glue.getContainingFile()));
        assertEquals("1 feature tag", provider.getHint(tag, tag.getContainingFile()));
        assertNull(provider.getHint(emptied, glue.getContainingFile()));
    }
}
