package io.pickleflow.editor.intellij.java;

import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

import java.util.List;

/**
 * A feature's hovers lead into the glue: a step to its definition, a value to its parameter type, a table to what
 * converts it, a tag to its {@code @Meta} type. Each link leads where Ctrl+click there does, to that declaration's own
 * documentation, and names it as the IDE names a symbol.
 */
public class PickleFlowFeatureHoverIntegrationTest extends LightJavaCodeInsightFixtureTestCase {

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
                import io.pickleflow.gherkin.model.tag.Meta;
                @Meta
                public @interface Smoke {}
                """);
        myFixture.addClass("""
                package demo;
                import io.pickleflow.glue.annotation.api.*;
                import java.util.List;
                public class CartSteps {
                    public record Item(String sku) {}
                    @ParameterType(value = "{sku}", regexps = "[A-Z]{3}-\\\\d{4}", description = "a stock keeping unit")
                    public String sku(String raw) { return raw; }
                    @DataTableType
                    public List<Item> items(io.pickleflow.gherkin.model.DataTable table) { return List.of(); }
                    @Given(value = "I add {sku} to the cart", description = "Puts an item in the cart.")
                    public void add(String sku) {}
                    @Given("the catalog has:")
                    public void catalog(List<Item> items) {}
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

    private HoverDocs hover(String text, int delta) {
        int at = FEATURE.indexOf(text);
        assertTrue(text, at >= 0);
        return HoverDocs.at(myFixture, at + delta);
    }
}
