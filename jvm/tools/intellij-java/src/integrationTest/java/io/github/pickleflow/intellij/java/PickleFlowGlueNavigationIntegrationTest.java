package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.hint.PsiImplementationViewElement;
import com.intellij.codeInsight.hint.PsiImplementationViewSession;
import com.intellij.codeInsight.navigation.GotoTargetHandler;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationOrUsageHandler2;
import com.intellij.codeInspection.deadCode.UnusedDeclarationInspection;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.lang.documentation.psi.UtilKt;
import com.intellij.navigation.GotoRelatedItem;
import com.intellij.navigation.NavigationItem;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.PsiReference;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.CodeInsightTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import com.intellij.usageView.UsageInfo;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.intellij.gherkin.api.GherkinHook;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Navigation between features and the glue that runs them, checked through what the IDE does for a person: Go to
 * Declaration, Quick Definition, Ctrl+hover, Find Usages, rename, Go to Implementation and gutter icons. Each test puts
 * the caret where a person would and asserts where they land, not only what a reference resolves to.
 */
public class PickleFlowGlueNavigationIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private static final String CART_STEPS = """
            package demo;
            import io.github.pickleflow.glue.annotation.api.*;
            public class CartSteps {
                @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", description = "a stock keeping unit")
                public String sku(String raw) { return raw; }
                @Given("I add {int} of {sku} to the cart")
                public void add(int count, String sku) {}
                @When("I swap {sku} for {sku}")
                public void swap(String from, String to) {}
            }
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        PickleFlowApiStubs.add(myFixture);
    }

    // ---- a step's values and their parameter types ----

    public void testEveryPartOfAStepGoesToItsOwnDeclaration() {
        myFixture.addClass(CART_STEPS);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add 2 of ABC-1234 to the cart
                  Scenario Outline: Add some
                    Given I add 3 of <item> to the cart
                    Examples:
                      | item     |
                      | XYZ-9876 |
                """);
        String text = feature.getText();

        assertEquals("CartSteps.java:add", goTo(feature, text.indexOf("I add 2")));
        assertEquals("CartSteps.java:sku", goTo(feature, text.indexOf("ABC-1234") + 3));
        assertEquals("a built-in type has no declaration of its own",
                "CartSteps.java:add", goTo(feature, text.indexOf(" 2 of") + 1));
        assertEquals("an outline's value is its column's",
                "cart.feature:item", goTo(feature, text.indexOf("<item>") + 2));

        assertEquals(List.of("CartSteps.java:sku"), quickDefinition(feature, text.indexOf("ABC-1234") + 3));
        assertEquals(List.of("CartSteps.java:add"), quickDefinition(feature, text.indexOf("I add 2")));
    }

    public void testCtrlHoverOnAValueShowsItsParameterTypesDeclaration() {
        myFixture.addClass(CART_STEPS);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add 2 of ABC-1234 to the cart
                """);
        int value = feature.getText().indexOf("ABC-1234") + 3;

        String info = quickNavigateInfo(feature, value);
        assertNotNull(info);
        assertTrue("the hover shows the parameter type, not the step: " + info,
                info.contains(">sku<") && !info.contains(">add<"));
    }

    public void testFindUsagesOfAParameterTypeListsEachValue() {
        PsiClass glue = myFixture.addClass(CART_STEPS);
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add 2 of ABC-1234 to the cart
                    When I swap XYZ-9876 for DEF-0001
                  Scenario Outline: Add some
                    Given I add 3 of <item> to the cart
                    Examples:
                      | item     |
                      | GHI-5555 |
                """);
        PsiMethod sku = glue.findMethodsByName("sku", false)[0];

        assertEquals("an Examples value is its column's <sku>'s",
                List.of("cart.feature:ABC-1234", "cart.feature:DEF-0001", "cart.feature:GHI-5555",
                        "cart.feature:XYZ-9876"),
                featureUsages(sku));
    }

    public void testFindUsagesOfAStepDefinitionFindsStepsNotNamingIt() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @Given("the cart is ready")
                    public void prepareBasket() {}
                }
                """);
        myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Ready
                    Given the cart is ready
                """);

        assertEquals(List.of("cart.feature:the cart is ready"),
                featureUsages(glue.findMethodsByName("prepareBasket", false)[0]));
    }

    public void testRenamingAParameterTypeFromAValueRenamesOnlyTheMethod() {
        PsiClass glue = myFixture.addClass(CART_STEPS);
        PsiFile feature = myFixture.configureByText("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add 2 of ABC-<caret>1234 to the cart
                """);
        String before = feature.getText();

        myFixture.renameElementAtCaret("stockKeepingUnit");

        assertEquals(1, glue.findMethodsByName("stockKeepingUnit", false).length);
        assertEquals(before, myFixture.getEditor().getDocument().getText());
    }

    public void testAParameterTypesGutterAndCountFollowItsValues() {
        myFixture.addFileToProject("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add 2 of ABC-1234 to the cart
                  Scenario: Swap
                    When I swap XYZ-9876 for DEF-0001
                """);
        myFixture.configureByText("CartSteps.java", CART_STEPS.replace("public String sku(", "public String <caret>sku("));
        PsiMethod sku = ((PsiJavaFile) myFixture.getFile()).getClasses()[0]
                .findMethodsByName("sku", false)[0];

        assertEquals("one row per step holding its values",
                List.of("cart.feature:Given I add 2 of ABC-1234 to the cart",
                        "cart.feature:When I swap XYZ-9876 for DEF-0001"),
                gutterTargetsAtCaret());
        assertEquals("the count is of the rows: a step holding two values is one use",
                "2 feature steps", new GlueCodeVisionProvider.Converters().getHint(sku, myFixture.getFile()));
    }

    public void testAParameterTypeIsUnusedOnlyWhenNoFeatureValueNorOutlineStepUsesIt() {
        myFixture.enableInspections(new UnusedParameterTypeInspection());
        myFixture.addFileToProject("cart.feature", """
                Feature: Cart
                  Scenario: Add
                    Given I add ABC-1234 to the cart
                  Scenario Outline: Pay
                    When I pay with <card>
                    Examples:
                      | card |
                      | 4111 |
                """);
        myFixture.configureByText("CartSteps.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class CartSteps {
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}")
                    public String sku(String raw) { return raw; }
                    @ParameterType(value = "{card}", regexps = "\\\\d{4}")
                    public String card(String raw) { return raw; }
                    @ParameterType(value = "{coupon}", regexps = "[A-Z]+")
                    public String coupon(String raw) { return raw; }
                    @Given("I add {sku} to the cart")
                    public void add(String sku) {}
                    @When("I pay with {card}")
                    public void pay(String card) {}
                    @When("I redeem {coupon}")
                    public void redeem(String coupon) {}
                }
                """);

        assertEquals(List.of("coupon"), problems(PickleFlowJavaBundle.message("inspection.unused.parameter.type.problem")));
    }

    public void testAStepItsDefinitionCannotServeStillGoesToIt() {
        myFixture.addClass("""
                package other;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class FarSteps {
                    @Given("a far away step")
                    public void far() {}
                }
                """);
        PsiFile feature = myFixture.configureByText("far.feature", """
                Feature: Far
                  Scenario: Reach
                    Given a far away step
                """);

        assertEquals("where what keeps it from the feature can be fixed",
                "FarSteps.java:far", goTo(feature, feature.getText().indexOf("far away")));
    }

    // ---- outlines: their columns and the values of their Examples ----

    private static final String OUTLINE = """
            Feature: Cart
              Scenario Outline: Add <count> of <sku>
                Given I add <count> of <sku> to the cart
                When I swap <sku> for ABC-1234

                Examples:
                  | count | sku      |
                  | 1     | XYZ-9876 |
            """;

    public void testAnExamplesValueGoesToTheParameterTypeItsColumnIsReadWith() {
        myFixture.addClass(CART_STEPS);
        PsiFile feature = myFixture.configureByText("cart.feature", OUTLINE);
        String text = feature.getText();

        assertEquals("CartSteps.java:sku", goTo(feature, text.indexOf("XYZ-9876") + 2));
        assertEquals("a built-in type has no declaration", "nowhere", goTo(feature, text.indexOf("| 1 ") + 2));
        assertEquals(List.of(), warnings());
    }

    public void testAnExamplesHeaderDeclaresItsColumn() {
        myFixture.addClass(CART_STEPS);
        PsiFile feature = myFixture.configureByText("cart.feature", OUTLINE);
        String text = feature.getText();
        int header = text.indexOf("| sku") + 2;

        assertEquals("from the outline's name", "cart.feature:sku", goTo(feature, text.indexOf("<sku>") + 1));
        assertEquals("from a step", "cart.feature:sku", goTo(feature, text.indexOf("of <sku> to") + 4));
        assertEquals("Go to Declaration on the header shows its usages", GotoDeclarationOrUsageHandler2.GTDUOutcome.SU,
                GotoDeclarationOrUsageHandler2.testGTDUOutcome(myFixture.getEditor(), feature, header));
        assertEquals(List.of("cart.feature:<sku>", "cart.feature:<sku>", "cart.feature:<sku>"),
                featureUsages(Objects.requireNonNull(feature.findElementAt(header))));
    }

    public void testRenamingAColumnRenamesItsOutlineParameters() {
        myFixture.addClass(CART_STEPS);
        myFixture.configureByText("cart.feature", OUTLINE.replace("| count | sku ", "| count | s<caret>ku "));

        myFixture.renameElementAtCaret("item");

        assertEquals("""
                Feature: Cart
                  Scenario Outline: Add <count> of <item>
                    Given I add <count> of <item> to the cart
                    When I swap <item> for ABC-1234

                    Examples:
                      | count | item      |
                      | 1     | XYZ-9876 |
                """, myFixture.getEditor().getDocument().getText());

        myFixture.getEditor().getCaretModel().moveToOffset(
                myFixture.getEditor().getDocument().getText().indexOf("add <count>") + 5);
        myFixture.renameElementAtCaret("amount");
        assertTrue(myFixture.getEditor().getDocument().getText(), myFixture.getEditor().getDocument().getText()
                .contains("Scenario Outline: Add <amount> of <item>"));
    }

    // ---- a step's DocString and table, and what converts them ----

    public void testADocStringGoesToWhatConvertsItForItsStep() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                import io.github.pickleflow.gherkin.model.DocString;
                import java.lang.reflect.Type;
                public class OrderSteps {
                    public record Order(String sku) {}
                    public record Note(String text) {}
                    @DocStringType({"json", "application/json"})
                    public Order fromJson(String body) { return null; }
                    @DocStringType
                    public Order fromText(String body) { return null; }
                    @DefaultConverter
                    public Object convert(Object from, Type to) { return null; }
                    @When("the shopper submits the order:")
                    public void submit(Order order) {}
                    @When("the shopper leaves a note:")
                    public void note(Note note) {}
                    @When("the shopper writes:")
                    public void write(DocString text) {}
                }
                """);
        PsiFile feature = myFixture.configureByText("order.feature", """
                Feature: Orders
                  Scenario: Submit
                    When the shopper submits the order:
                      \"""JSON
                      {"sku": "ABC"}
                      \"""
                    When the shopper submits the order:
                      \"""
                      ABC
                      \"""
                    When the shopper leaves a note:
                      \"""xml
                      <note/>
                      \"""
                    When the shopper writes:
                      \"""json
                      {}
                      \"""
                """);
        String text = feature.getText();

        assertEquals("by its content type, in any case",
                "OrderSteps.java:fromJson", goTo(feature, text.indexOf("JSON") + 1));
        assertEquals("by its opening fence when it has no content type",
                "OrderSteps.java:fromText", goTo(feature, text.indexOf("\"\"\"\n      ABC") + 1));
        assertEquals("what no converter takes, the default converter does",
                "OrderSteps.java:convert", goTo(feature, text.indexOf("xml") + 1));
        assertEquals("a step taking the DocString as it is",
                "nowhere", goTo(feature, text.indexOf("json\n") + 1));
        assertEquals(List.of("OrderSteps.java:fromJson"), quickDefinition(feature, text.indexOf("JSON") + 1));

        assertEquals(List.of("order.feature:JSON"),
                featureUsages(glue.findMethodsByName("fromJson", false)[0]));
        assertEquals(List.of(), warnings());
    }

    public void testATableGoesToWhatConvertsItFromItsFirstRow() {
        PsiClass glue = myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                import io.github.pickleflow.gherkin.model.DataTable;
                import java.util.List;
                public class CustomerSteps {
                    public record Customer(String name, String email) {}
                    @DataTableType
                    public List<Customer> customers(DataTable table) { return null; }
                    @DataTableType
                    public Customer customer(DataTable table) { return null; }
                    @Given("these customers:")
                    public void these(List<Customer> customers) {}
                    @Given("that customer:")
                    public void that(@Transpose Customer customer) {}
                    @Given("this table:")
                    public void raw(DataTable table) {}
                }
                """);
        PsiFile feature = myFixture.configureByText("customers.feature", """
                Feature: Customers
                  Scenario: Know
                    Given these customers:
                      | name | email         |
                      | Ann  | ann@shop.test |
                    Given that customer:
                      | name  | Bob           |
                      | email | bob@shop.test |
                    Given this table:
                      | anything |
                """);
        String text = feature.getText();

        assertEquals("CustomerSteps.java:customers", goTo(feature, text.indexOf("email ") + 1));
        assertEquals("nowhere", goTo(feature, text.indexOf("Ann") + 1));
        assertEquals("a transposed table too, its first row being its first name",
                "CustomerSteps.java:customer", goTo(feature, text.indexOf("Bob") + 1));
        assertEquals("a step taking the table as it is", "nowhere", goTo(feature, text.indexOf("anything") + 1));

        assertEquals(List.of("customers.feature:| name | email         |"),
                featureUsages(glue.findMethodsByName("customers", false)[0]));
        assertEquals(List.of(), warnings());
    }

    // ---- a tag's constants ----

    private static final String RETRY = """
            package demo;
            import io.github.pickleflow.gherkin.annotation.api.Meta;
            @Meta
            public @interface Retry {
                enum Mode { FAST, FULL, NEVER_GIVEN }
                Mode mode() default Mode.FAST;
                Mode[] modes() default {};
                int max() default 2;
            }
            """;

    public void testAnEnumConstantInATagGoesToItsDeclaration() {
        myFixture.addClass(RETRY);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Speed {
                    Retry.Mode value();
                }
                """);
        PsiFile feature = myFixture.configureByText("retry.feature", """
                # extended: true
                @Retry(mode = FAST, modes = [FULL], max = 3)
                @Speed(FULL)
                Feature: Retried
                  Scenario: Flaky
                    Given ok
                """);
        String text = feature.getText();

        assertEquals("Retry.java:FAST", goTo(feature, text.indexOf("FAST") + 1));
        assertEquals("in a list", "Retry.java:FULL", goTo(feature, text.indexOf("FULL") + 1));
        assertEquals("as an unnamed value", "Retry.java:FULL", goTo(feature, text.indexOf("(FULL") + 2));
        assertEquals("the attribute's name still goes to the attribute",
                "Retry.java:mode", goTo(feature, text.indexOf("mode ") + 1));
        assertEquals("nowhere", goTo(feature, text.indexOf("3)")));
        assertEquals(List.of(), warnings());
    }

    public void testRenamingAnEnumConstantFromATagRenamesItEverywhere() {
        PsiClass retry = myFixture.addClass(RETRY);
        myFixture.configureByText("retry.feature", """
                # extended: true
                @Retry(mode = FA<caret>ST, modes = [FAST, FULL])
                Feature: Retried
                  Scenario: Flaky
                    Given ok
                """);

        myFixture.renameElementAtCaret("QUICK");

        assertTrue(retry.getText(), retry.getText().contains("Mode mode() default Mode.QUICK;"));
        assertTrue(myFixture.getEditor().getDocument().getText(), myFixture.getEditor().getDocument().getText()
                .contains("@Retry(mode = QUICK, modes = [QUICK, FULL])"));
    }

    public void testAnEnumConstantOnlyATagGivesIsNotReportedUnused() {
        myFixture.enableInspections(new UnusedDeclarationInspection(true));
        myFixture.addFileToProject("retry.feature", """
                # extended: true
                @Retry(modes = [FULL])
                Feature: Retried
                  Scenario: Flaky
                    Given ok
                """);
        myFixture.configureByText("Retry.java", RETRY);

        List<String> unused = myFixture.doHighlighting().stream()
                .filter(info -> info.getDescription() != null && info.getDescription().contains("never used"))
                .map(HighlightInfo::getText)
                .toList();
        assertEquals(List.of("NEVER_GIVEN"), unused);
    }

    public void testAnObjectInATagGoesToItsAttributesAndConstants() {
        myFixture.addClass(RETRY);
        myFixture.addClass("""
                package demo;
                public @interface Window { int start() default 0; Retry.Mode mode() default Retry.Mode.FAST; }
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Timed { Window window(); Window[] windows() default {}; }
                """);
        PsiFile feature = myFixture.configureByText("timed.feature", """
                # extended: true
                @Timed(window = {start = 1, mode = FULL}, windows = [{mode = FAST}])
                Feature: Timed
                  Scenario: Slow
                    Given ok
                """);
        String text = feature.getText();

        assertEquals("Timed.java:window", goTo(feature, text.indexOf("window ") + 1));
        assertEquals("Window.java:start", goTo(feature, text.indexOf("start") + 1));
        assertEquals("Window.java:mode", goTo(feature, text.indexOf("mode = FULL") + 1));
        assertEquals("Retry.java:FULL", goTo(feature, text.indexOf("FULL") + 1));
        assertEquals("in an array of objects", "Retry.java:FAST", goTo(feature, text.indexOf("FAST") + 1));
        assertEquals(List.of(), warnings());
    }

    // ---- a tag's policy ----

    public void testGoToImplementationOnATagLeadsToItsPolicyAndOnlyThere() {
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public interface Middleware {}
                """);
        myFixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.CLASS)
                @Target(ElementType.ANNOTATION_TYPE)
                public @interface PolicyBy {
                    Class<? extends io.github.pickleflow.platform.api.Middleware> value();
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.PolicyBy;
                @Meta
                @PolicyBy(RetryPolicy.class)
                public @interface Retry {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                public final class RetryPolicy implements io.github.pickleflow.platform.api.Middleware {
                    public RetryPolicy(Retry tag) {}
                }
                """);
        PsiFile feature = myFixture.configureByText("retry.feature", """
                # extended: true
                @Retry @Smoke
                Feature: Retried
                  Scenario: Flaky
                    Given ok
                """);
        String text = feature.getText();

        assertEquals(List.of("RetryPolicy.java:RetryPolicy"), implementations(feature, text.indexOf("Retry") + 1));
        assertEquals("a tag with no policy stays on its type, as any class nothing implements does",
                List.of("Smoke.java:Smoke"), implementations(feature, text.indexOf("Smoke") + 1));
        assertEquals("Quick Definition shows the tag's type, then its policy",
                List.of("Retry.java:Retry", "RetryPolicy.java:RetryPolicy"),
                quickDefinition(feature, text.indexOf("Retry") + 1));
    }

    public void testGoToImplementationOnATagLeadsToItsPolicyThenItsConfigurers() {
        PickleFlowApiStubs.addConfigurers(myFixture);
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public interface Middleware {}
                """);
        myFixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.CLASS)
                @Target(ElementType.ANNOTATION_TYPE)
                public @interface PolicyBy {
                    Class<? extends io.github.pickleflow.platform.api.Middleware> value();
                }
                """);
        for (String name : List.of("ContextConfigurer", "DataConfigurer", "SeedConfigurer")) {
            myFixture.addClass("""
                    package demo;
                    public class %s implements io.github.pickleflow.platform.api.Configurer {}
                    """.formatted(name));
        }
        myFixture.addClass("""
                package demo;
                public final class RetryPolicy implements io.github.pickleflow.platform.api.Middleware {
                    public RetryPolicy(Stored tag) {}
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @ConfiguredBy(SeedConfigurer.class)
                public @interface WithSeed {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.*;
                @Meta
                @PolicyBy(RetryPolicy.class)
                @ConfiguredBy(ContextConfigurer.class)
                @ConfiguredBy(DataConfigurer.class)
                @WithSeed
                public @interface Stored {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @ConfiguredBy(ContextConfigurer.class)
                public @interface Spring {}
                """);
        PsiFile feature = myFixture.configureByText("stored.feature", """
                # extended: true
                @Stored @Spring
                Feature: Stored
                  Scenario: Kept
                    Given ok
                """);
        String text = feature.getText();

        assertEquals("its policy, then its configurers, a composed one's too",
                List.of("ContextConfigurer.java:ContextConfigurer", "DataConfigurer.java:DataConfigurer",
                        "RetryPolicy.java:RetryPolicy", "SeedConfigurer.java:SeedConfigurer"),
                sorted(implementations(feature, text.indexOf("Stored") + 1)));
        assertEquals("a tag with only a configurer leads to it",
                List.of("ContextConfigurer.java:ContextConfigurer"),
                implementations(feature, text.indexOf("Spring") + 1));
    }

    private static List<String> sorted(List<String> list) {
        List<String> copy = new ArrayList<>(list);
        copy.sort(null);
        return copy;
    }

    // ---- hooks ----

    public void testANodeIsWrappedByTheHooksSelectingItInTheirOrder() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    @Where("@db")
                    public void inTransaction(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario", order = -1)
                    public void timed(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "feature")
                    public void browser(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "rule")
                    @Where("@slow")
                    public void slowRules(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "rule")
                    @Where("@db")
                    public void storedRules(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        myFixture.configureByText("shop.feature", """
                Feature: Shop

                  @db
                  Scenario: Pay
                    Given ok

                  Scenario Outline: Browse <page>
                    Given ok

                    @db
                    Examples:
                      | page |
                      | home |

                  @slow
                  Rule: Returns

                    Scenario: Return
                      Given ok
                """);

        assertEquals(Map.of(
                "Feature: Shop", List.of("Hooks.java:browser"),
                "Scenario: Pay", List.of("Hooks.java:timed", "Hooks.java:inTransaction"),
                "Scenario Outline: Browse <page>", List.of("Hooks.java:timed", "Hooks.java:inTransaction"),
                "Rule: Returns", List.of("Hooks.java:slowRules"),
                "Scenario: Return", List.of("Hooks.java:timed")), hookMarkers());
    }

    public void testHooksAreReadAsTheRuntimeReadsThem() {
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import java.lang.annotation.*;
                @Meta
                @Target({ElementType.METHOD, ElementType.TYPE})
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                import java.lang.annotation.*;
                @Around(scope = "scenario")
                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                public @interface AroundScenario {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @AroundScenario
                    public void composed(io.github.pickleflow.platform.api.Execution run) {}
                    @Smoke
                    @Around(scope = "scenario")
                    public void smokeOnly(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario")
                    @Around(scope = "feature")
                    public void twice(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario")
                    @Where("@db AND")
                    public void broken(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        myFixture.addClass("""
                package other;
                import io.github.pickleflow.glue.annotation.api.*;
                @Glue(visibility = Glue.Visibility.PACKAGE)
                public class OtherHooks {
                    @Around(scope = "scenario")
                    public void elsewhere(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        myFixture.configureByText("shop.feature", """
                # extended: true
                Feature: Shop

                  @Smoke
                  Scenario: Smoke test
                    Given ok

                  Scenario: Plain
                    Given ok
                """);

        assertEquals(Map.of(
                "Feature: Shop", List.of("Hooks.java:twice"),
                "Scenario: Smoke test", List.of("Hooks.java:composed", "Hooks.java:smokeOnly", "Hooks.java:twice"),
                "Scenario: Plain", List.of("Hooks.java:composed", "Hooks.java:twice")), hookMarkers());
    }

    public void testAConfigurerThatConfiguresNothingIsReported() {
        myFixture.enableInspections(new UnusedConfigurerInspection());
        PickleFlowApiStubs.addConfigurers(myFixture);
        List<PsiClass> configurers = new ArrayList<>();
        for (String name : List.of("Used", "UntaggedOnly", "QueryNone", "Unbound")) {
            configurers.add(myFixture.addClass("""
                    package demo;
                    public class %sConfigurer implements io.github.pickleflow.platform.api.Configurer {}
                    """.formatted(name)));
        }
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @ConfiguredBy(UsedConfigurer.class)
                public @interface Db {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @ConfiguredBy(UntaggedOnlyConfigurer.class)
                public @interface Unwritten {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.Where;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Where("@Unwritten")
                @ConfiguredBy(QueryNoneConfigurer.class)
                public class NoScenarios {}
                """);
        myFixture.addFileToProject("store.feature", """
                # extended: true
                Feature: Store
                  @Db
                  Scenario: Kept
                    Given ok
                """);
        String description = PickleFlowJavaBundle.message("inspection.unused.configurer.problem");

        List<String> reported = new ArrayList<>();
        for (PsiClass configurer : configurers) {
            myFixture.configureFromExistingVirtualFile(configurer.getContainingFile().getVirtualFile());
            reported.addAll(problems(description));
        }

        assertEquals("one whose tag no feature carries, and one whose query selects nothing; one bound nowhere is left "
                        + "to the unused-declaration inspection",
                List.of("UntaggedOnlyConfigurer", "QueryNoneConfigurer"), reported);
    }

    public void testAHookLeadsToWhatItWrapsAndIsToldWhenThatIsNothing() {
        myFixture.enableInspections(new UnusedHookInspection());
        myFixture.addFileToProject("shop.feature", """
                @web
                Feature: Shop

                  @db
                  Scenario: Pay
                    Given ok

                  Scenario: Browse
                    Given ok

                  Scenario Outline: Refund <item>
                    Given ok

                    @db
                    Examples:
                      | item |
                      | book |
                """);
        myFixture.configureByText("Hooks.java", """
                package demo;
                import io.github.pickleflow.glue.annotation.api.*;
                public class Hooks {
                    @Around(scope = "scenario")
                    @Where("@db")
                    public void <caret>inTransaction(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "feature")
                    public void browser(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "scenario")
                    @Where("@nothing")
                    public void never(io.github.pickleflow.platform.api.Execution run) {}
                    @Around(scope = "run")
                    public void wholeRun(io.github.pickleflow.platform.api.Execution run) {}
                }
                """);
        PsiClass hooks = ((PsiJavaFile) myFixture.getFile()).getClasses()[0];
        GlueCodeVisionProvider vision = new GlueCodeVisionProvider.Hooks();

        List<PsiElement> wrapped = new ArrayList<>();
        for (GutterMark gutter : myFixture.findGuttersAtCaret()) {
            wrapped.addAll(targetsOf(gutter));
        }
        assertEquals(List.of("Scenario: Pay", "Scenario Outline: Refund <item>"), wrapped.stream()
                .map(node -> Objects.requireNonNull(((NavigationItem) node).getPresentation()).getPresentableText())
                .toList());
        PsiFile feature = wrapped.get(0).getContainingFile();
        assertEquals("it leads to the header, past the tags above it",
                feature.getText().indexOf("Scenario: Pay"), wrapped.get(0).getTextOffset());

        assertEquals("wraps 2 scenarios", vision.getHint(hooks.findMethodsByName("inTransaction", false)[0],
                myFixture.getFile()));
        assertEquals("wraps 1 feature", vision.getHint(hooks.findMethodsByName("browser", false)[0],
                myFixture.getFile()));
        assertEquals("a hook of the run's scope wraps no node, and is not one that never runs",
                List.of("never"), problems(PickleFlowJavaBundle.message("inspection.unused.hook.problem")));
    }

    public void testAPolicyLeadsToTheTagsItIsGivenTo() {
        myFixture.addClass("""
                package io.github.pickleflow.platform.api;
                public interface Middleware {}
                """);
        myFixture.addClass("""
                package io.github.pickleflow.glue.annotation.api;
                import java.lang.annotation.*;
                @Retention(RetentionPolicy.CLASS)
                @Target(ElementType.ANNOTATION_TYPE)
                public @interface PolicyBy {
                    Class<? extends io.github.pickleflow.platform.api.Middleware> value();
                }
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.PolicyBy;
                @Meta
                @PolicyBy(RetryPolicy.class)
                public @interface Retry {}
                """);
        myFixture.addFileToProject("retry.feature", """
                # extended: true
                @Retry
                Feature: Retried
                  @Retry
                  Scenario: Flaky
                    Given ok
                """);
        myFixture.configureByText("RetryPolicy.java", """
                package demo;
                public final class <caret>RetryPolicy implements io.github.pickleflow.platform.api.Middleware {
                    public RetryPolicy(Retry tag) {}
                }
                """);

        assertEquals(List.of("retry.feature:@Retry", "retry.feature:@Retry"), gutterTargetsAtCaret());
        assertEquals("2 feature tags", new GlueCodeVisionProvider.Tags().getHint(
                ((PsiJavaFile) myFixture.getFile()).getClasses()[0], myFixture.getFile()));
    }

    public void testAConfigurerLeadsToWhatItConfigures() {
        PickleFlowApiStubs.addConfigurers(myFixture);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Meta
                @ConfiguredBy(StoreConfigurer.class)
                public @interface Db {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.glue.annotation.api.Where;
                import io.github.pickleflow.glue.annotation.api.ConfiguredBy;
                @Where("@Slow")
                @ConfiguredBy(StoreConfigurer.class)
                public class SlowScenarios {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Slow {}
                """);
        myFixture.addFileToProject("store.feature", """
                # extended: true
                @Db
                Feature: Store

                  @Db @Slow
                  Scenario: Both bind it
                    Given ok

                  @Slow
                  Scenario: Its query binds it
                    Given ok

                  Scenario: Nothing binds it
                    Given ok

                  Rule: Returns
                    @Db
                    Scenario: Its tag binds it
                      Given ok
                """);
        myFixture.configureByText("StoreConfigurer.java", """
                package demo;
                public class <caret>StoreConfigurer implements io.github.pickleflow.platform.api.Configurer {}
                """);

        List<String> configured = new ArrayList<>();
        for (GutterMark gutter : myFixture.findGuttersAtCaret()) {
            for (PsiElement target : targetsOf(gutter)) {
                // a node's text starts with its tags: its header is its first line that is none
                configured.add(target.getText().lines().map(String::strip)
                        .filter(line -> !line.startsWith("@")).findFirst().orElse(""));
            }
        }
        assertEquals("each node once, in file order, however many of its bindings select it",
                List.of("Feature: Store", "Scenario: Both bind it", "Scenario: Its query binds it",
                        "Scenario: Its tag binds it"), configured);
        assertEquals("configures 1 feature, 3 scenarios", new GlueCodeVisionProvider.Configurers().getHint(
                ((PsiJavaFile) myFixture.getFile()).getClasses()[0], myFixture.getFile()));
    }

    // ---- helpers ----

    /**
     * Puts the caret at {@code offset} of {@code feature}, runs Go to Declaration as a person does, and names where it
     * landed: the file and the text there, or {@code "nowhere"} when it did not move.
     */
    private String goTo(PsiFile feature, int offset) {
        myFixture.openFileInEditor(feature.getVirtualFile());
        myFixture.getEditor().getCaretModel().moveToOffset(offset);
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        Editor selected = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(selected);
        PsiFile landed = PsiDocumentManager.getInstance(getProject()).getPsiFile(selected.getDocument());
        assertNotNull(landed);
        int at = selected.getCaretModel().getOffset();
        if (landed.equals(feature) && at == offset) {
            return "nowhere";
        }
        PsiElement leaf = landed.findElementAt(at);
        return landed.getName() + ":" + (leaf != null ? leaf.getText().strip() : "");
    }

    /** What Quick Definition shows with the caret at {@code offset} of {@code feature}. */
    private List<String> quickDefinition(PsiFile feature, int offset) {
        myFixture.openFileInEditor(feature.getVirtualFile());
        myFixture.getEditor().getCaretModel().moveToOffset(offset);
        PsiImplementationViewSession session = PsiImplementationViewSession.create(SimpleDataContext.builder()
                .add(CommonDataKeys.PROJECT, getProject())
                .add(CommonDataKeys.EDITOR, myFixture.getEditor())
                .add(CommonDataKeys.PSI_FILE, feature)
                .build(), getProject(), false, true);
        if (session == null) {
            return List.of();
        }
        return session.getImplementationElements().stream()
                .map(element -> describe(Objects.requireNonNull(
                        ((PsiImplementationViewElement) element).getPsiElement())))
                .toList();
    }

    /** What Go to Implementation offers with the caret at {@code offset} of {@code feature}. */
    private List<String> implementations(PsiFile feature, int offset) {
        myFixture.openFileInEditor(feature.getVirtualFile());
        myFixture.getEditor().getCaretModel().moveToOffset(offset);
        GotoTargetHandler.GotoData data = CodeInsightTestUtil.gotoImplementation(myFixture.getEditor(), feature);
        return Arrays.stream(data.targets).map(this::describe).toList();
    }

    /** The one-line description Ctrl+hover shows at {@code offset} of {@code feature}. */
    @SuppressWarnings({"UnstableApiUsage", "OverrideOnly"}) // test-only probe of IDE internals
    private @Nullable String quickNavigateInfo(PsiFile feature, int offset) {
        PsiElement leaf = feature.findElementAt(offset);
        PsiReference ref = feature.findReferenceAt(offset);
        PsiElement target = ref != null ? ref.resolve() : null;
        assertNotNull("nothing to hover at " + offset, target);
        List<DocumentationTarget> targets = UtilKt.psiDocumentationTargets(target, leaf);
        return targets.isEmpty() ? null : targets.get(0).computeDocumentationHint();
    }

    /** The feature-file usages Find Usages lists for {@code target}, each as its file and text, sorted. */
    private List<String> featureUsages(PsiElement target) {
        List<String> usages = new ArrayList<>();
        for (UsageInfo usage : myFixture.findUsages(target)) {
            PsiElement element = usage.getElement();
            if (element == null || !element.getContainingFile().getName().endsWith(".feature")) {
                continue;
            }
            String text = usage.getRangeInElement() != null
                    ? usage.getRangeInElement().substring(element.getText())
                    : element.getText();
            usages.add(element.getContainingFile().getName() + ":" + text);
        }
        usages.sort(null);
        return usages;
    }

    /** Where the gutter icon at the caret leads, each as its file and text, sorted. */
    private List<String> gutterTargetsAtCaret() {
        List<String> targets = new ArrayList<>();
        for (GutterMark gutter : myFixture.findGuttersAtCaret()) {
            for (PsiElement target : targetsOf(gutter)) {
                targets.add(target.getContainingFile().getName() + ":" + target.getText());
            }
        }
        targets.sort(null);
        return targets;
    }

    /** The hooks wrapping each feature, rule and scenario of the open feature, by its header, outermost first. */
    private Map<String, List<String>> hookMarkers() {
        Document document = myFixture.getEditor().getDocument();
        var analysis = ExtendedGherkinLanguageService.getInstance(getProject()).analyze(myFixture.getFile());
        Map<String, List<String>> markers = new TreeMap<>();
        for (int line = 0; line < document.getLineCount(); line++) {
            String header = document.getText(new TextRange(
                    document.getLineStartOffset(line), document.getLineEndOffset(line))).strip();
            NodeKind kind = header.startsWith("Feature:") ? NodeKind.FEATURE
                    : header.startsWith("Rule:") ? NodeKind.RULE
                    : header.startsWith("Scenario") ? NodeKind.SCENARIO
                    : null;
            if (kind == null) {
                continue;
            }
            int keyword = document.getLineStartOffset(line) + document.getText(new TextRange(
                    document.getLineStartOffset(line), document.getLineEndOffset(line))).indexOf(header);
            SyntaxNode node = null;
            for (SyntaxNode enclosing : analysis.tree().nodesAt(keyword)) {
                if (enclosing.kind() == kind) {
                    node = enclosing;
                }
            }
            if (node == null) {
                continue;
            }
            List<String> hooks = new ArrayList<>();
            for (GherkinHook hook : analysis.hooks().wrapping(node)) {
                PsiElement target = analysis.glue().hookResolver().apply(hook.id());
                if (target != null) {
                    hooks.add(describe(target));
                }
            }
            if (!hooks.isEmpty()) {
                markers.put(header, hooks);
            }
        }
        return markers;
    }

    private static List<PsiElement> targetsOf(GutterMark gutter) {
        LineMarkerInfo<?> info = ((LineMarkerInfo.LineMarkerGutterIconRenderer<?>) gutter).getLineMarkerInfo();
        if (!(info instanceof RelatedItemLineMarkerInfo<?> related)) {
            return List.of();
        }
        List<PsiElement> targets = new ArrayList<>();
        for (GotoRelatedItem item : related.createGotoRelatedItems()) {
            if (item.getElement() != null) {
                targets.add(item.getElement());
            }
        }
        return targets;
    }

    private String describe(PsiElement element) {
        String name = element instanceof PsiNamedElement named ? named.getName() : element.getText();
        return element.getContainingFile().getName() + ":" + name;
    }

    private List<String> problems(String description) {
        return myFixture.doHighlighting().stream()
                .filter(info -> description.equals(info.getDescription()))
                .map(HighlightInfo::getText)
                .toList();
    }

    private List<String> warnings() {
        return myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                .map(HighlightInfo::getDescription)
                .toList();
    }
}
