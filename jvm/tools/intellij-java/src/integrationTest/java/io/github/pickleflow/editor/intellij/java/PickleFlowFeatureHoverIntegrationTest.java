package io.github.pickleflow.editor.intellij.java;

import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

import java.util.List;

/**
 * A feature's hovers lead into the glue: a step to its definition, a value to its parameter type, a table to what
 * converts it, a tag to its {@code @Meta} type. Each link leads where Ctrl+click there does, to that declaration's own
 * documentation, and names it as the IDE names a symbol.
 */
public class PickleFlowFeatureHoverIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

    @Override
    protected LightProjectDescriptor getProjectDescriptor() {
        return PickleFlowTestProjects.WITH_JDK;
    }

    private static final String FEATURE = """
            # extended: true
            Feature: Cart
              @Smoke
              Scenario: Add
                Given I add ABC-1234 to the cart
                And the catalog has:
                  | sku      |
                  | ABC-1234 |
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        PickleFlowApiStubs.add(myFixture);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.annotation.api.Meta;
                @Meta
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                import io.github.pickleflow.gherkin.model.step.StepType;
                import io.github.pickleflow.glue.annotation.api.*;
                import java.util.List;
                public class CartSteps {
                    public record Item(String sku) {}
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", description = "a stock keeping unit")
                    public String sku(String raw) { return raw; }
                    @DataTableType
                    public List<Item> items(io.github.pickleflow.gherkin.model.DataTable table) { return List.of(); }
                    @Given(value = "I add {sku} to the cart", description = "Puts an item in the cart.")
                    public void add(String sku) {}
                    @Given("the catalog has:")
                    public void catalog(List<Item> items) {}
                    @Given("I have {int} apples")
                    public void apples(int count) {}
                    @Step(value = "^I wait (\\\\d+) ms$", kind = StepType.Kind.GIVEN,
                            patternKind = StepType.PatternKind.REGEX)
                    public void waitMs(int ms) {}
                    @Given("{sku}")
                    public void singleSku(String sku) {}
                    @Given("I say {string}")
                    public void say(String message) {}
                    @DocStringType("json")
                    public String json(String body) { return body; }
                    @Given("the payload:")
                    public void payload(String body) {}
                }
                """);
        myFixture.configureByText("cart.feature", FEATURE);
    }

    public void testAStepLeadsToItsDefinitionAndItsValuesToTheirParameterType() {
        HoverDocs step = hover("I add", 1);

        assertEquals("Given I add ABC-1234 to the cart", step.title());
        String text = step.text();
        assertTrue(text, text.startsWith("Given I add ABC-1234 to the cart\nPuts an item in the cart.\n"));
        assertTrue(text, text.contains("Pattern:\nGiven I add {sku} to the cart\n"));
        assertTrue("the definition, named as the IDE names a method: " + text,
                text.contains("Definition:\nadd(String) of demo.CartSteps\n"));
        assertTrue("each value, with what reads it: " + text,
                text.contains("Values:\nABC-1234  sku(String) of demo.CartSteps\n"));

        assertEquals("the definition's own documentation", "add(String)", step.follow("add(String)").title());
        assertEquals("the parameter type's", "sku(String)", step.follow("sku(String)").title());
    }

    public void testATableLeadsToWhatConvertsIt() {
        HoverDocs step = hover("the catalog", 1);

        assertTrue(step.text(), step.text().contains("Table:\nitems(DataTable) of demo.CartSteps\n"));
        assertEquals("items(DataTable)", step.follow("items(DataTable)").title());
    }

    public void testAValueSaysWhatItsParameterTypeAcceptsAndLeadsBackToItsStep() {
        HoverDocs value = hover("ABC-1234", 2);

        assertEquals("ABC-1234", value.title());
        String text = value.text();
        assertTrue(text, text.startsWith("ABC-1234 : {sku}\na stock keeping unit\n"));
        assertTrue(text, text.contains("Matches:\n[A-Z]{3}-\\d{4}\n"));
        assertEquals("Given I add ABC-1234 to the cart", value.follow("Given I add ABC-1234 to the cart").title());
    }

    public void testATagLeadsToItsMetaType() {
        HoverDocs tag = hover("@Smoke", 1);

        assertTrue(tag.text(), tag.text().startsWith("@Smoke\n"));
        assertTrue("named as the IDE names a class: " + tag.text(), tag.text().contains("Declared by:\nSmoke (demo)\n"));
        assertEquals("Smoke", tag.follow("Smoke").title());
    }

    public void testJumpToSourceGoesToTheDeclarationDocumented() {
        assertEquals("a step: its definition, where Ctrl+click goes", "CartSteps.java:add(String sku) {}",
                hover("I add", 1).jumpToSource(getProject()));
        assertEquals("a value: its parameter type", "CartSteps.java:sku(String raw) { return raw; }",
                hover("ABC-1234", 2).jumpToSource(getProject()));
        assertEquals("a table step: its definition", "CartSteps.java:catalog(List<Item> items) {}",
                hover("the catalog", 1).jumpToSource(getProject()));
        assertEquals("a tag: its @Meta type", "Smoke.java:Smoke {}", hover("@Smoke", 1).jumpToSource(getProject()));
    }

    public void testEveryLinkOfAStepLeadsSomewhere() {
        HoverDocs step = hover("I add", 1);
        List<String> links = step.links();

        assertFalse(links.isEmpty());
        for (String link : links) {
            assertFalse(link + " leads to a titled documentation", step.follow(link).title().isBlank());
        }
    }

    public void testBuiltInAndRegexValuesDoNotLinkToStepDefinition() {
        String text = """
                # extended: true
                Feature: Counts
                  Scenario: Math
                    Given I have 5 apples
                    Given I wait 10 ms
                """;
        myFixture.configureByText("counts.feature", text);

        HoverDocs intStep = HoverDocs.at(myFixture, text.indexOf("I have") + 1);
        assertTrue(intStep.text(), intStep.text().contains("Values:\n5\n"));
        assertFalse("built-in {int} does not link to apples(int): " + intStep.text(),
                intStep.text().contains("5  apples"));

        HoverDocs intValue = HoverDocs.at(myFixture, text.indexOf("5 apples"));
        assertEquals("5", intValue.title());
        assertFalse("built-in {int} has no Parameter type section: " + intValue.text(),
                intValue.text().contains("Parameter type:"));
        assertNull("built-in {int} has no Jump to Source", intValue.jumpToSource(getProject()));

        HoverDocs regexStep = HoverDocs.at(myFixture, text.indexOf("I wait") + 1);
        assertTrue(regexStep.text(), regexStep.text().contains("Values:\n10\n"));
        assertFalse("regex capture does not link to waitMs(int): " + regexStep.text(),
                regexStep.text().contains("10  waitMs"));
    }

    public void testStepWhoseWholeTextIsOneValueStillLinksToStepDefinition() {
        String text = """
                # extended: true
                Feature: Single
                  Scenario: Exact
                    Given ABC-1234
                """;
        myFixture.configureByText("single.feature", text);

        HoverDocs step = HoverDocs.at(myFixture, text.indexOf("Given ABC-1234") + 1);
        assertTrue(step.text(), step.text().contains("Definition:\nsingleSku(String) of demo.CartSteps\n"));
        assertEquals("singleSku(String)", step.follow("singleSku(String)").title());
        assertEquals("CartSteps.java:singleSku(String sku) {}", step.jumpToSource(getProject()));

        HoverDocs value = HoverDocs.at(myFixture, text.indexOf("ABC-1234") + 2);
        assertEquals("ABC-1234", value.title());
        assertEquals("sku(String)", value.follow("sku(String)").title());
        assertEquals("CartSteps.java:sku(String raw) { return raw; }", value.jumpToSource(getProject()));
    }

    public void testNestedColumnInsideArgumentIsHighlightedAndDataTableOrDocStringDocsResolve() {
        String text = """
                # extended: true
                Feature: Nested
                  Scenario Outline: Greet <item>
                    Given I say "hello <item>!"
                    And the catalog has:
                      |<item>|
                      | book |
                    And the payload:
                      \"""json
                      {}
                      \"""
                    Examples:
                      | item |
                      | a    |
                """;
        myFixture.configureByText("nested.feature", text);

        HoverDocs step = HoverDocs.at(myFixture, text.indexOf("I say") + 1);
        String definition = step.html().substring(0, step.html().indexOf("</pre>"));
        assertTrue("contains escaped <item>: " + definition, definition.contains("&lt;item&gt;"));
        assertFalse("splits <item> out of surrounding string argument span: " + definition,
                definition.contains("\"hello &lt;item&gt;!\""));

        HoverDocs tightTableStep = HoverDocs.at(myFixture, text.indexOf("the catalog") + 1);
        assertTrue(tightTableStep.text(), tightTableStep.text().contains("Table:\nitems(DataTable) of demo.CartSteps\n"));

        HoverDocs tableHeader = HoverDocs.at(myFixture, text.indexOf("|<item>|"));
        assertEquals("items(DataTable)", tableHeader.title());

        HoverDocs docStringType = HoverDocs.at(myFixture, text.indexOf("json"));
        assertEquals("json(String)", docStringType.title());
    }

    private HoverDocs hover(String text, int delta) {
        int at = FEATURE.indexOf(text);
        assertTrue(text, at >= 0);
        return HoverDocs.at(myFixture, at + delta);
    }
}
