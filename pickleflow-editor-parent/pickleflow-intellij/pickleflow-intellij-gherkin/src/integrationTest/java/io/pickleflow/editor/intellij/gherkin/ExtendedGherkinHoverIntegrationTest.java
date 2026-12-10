package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.lang.documentation.DocumentationMarkup;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Every hover of a feature file has the one layout of the platform's documentation: a definition written as code in
 * the editor's colors, its description, its sections, and a location line; it names its subject with an icon, leads to
 * its text, and links to what it names, a link leading where Ctrl+click there does.
 */
public class ExtendedGherkinHoverIntegrationTest extends BasePlatformTestCase {

    private static final TagType RETRY = new TagType("demo.Retry", "retry", List.of(),
            "Runs a failed scenario again. Up to its attempts.",
            List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "",
            List.of(TagAttribute.of("attempts", AttributeType.of(AttributeType.Kind.INT), 3)), List.of());

    private static final String SHOP = """
            # extended: true
            @retry
            Feature: Shop
              People buy things.

              Background:
                Given a shop

              Scenario: Browse
                Given a page

              Rule: Cart
                Background:
                  Given a cart

                Scenario Outline: Add <item>
                  Given I add <item>
                  Then the cart has <item>

                  Examples: Small
                    | item |
                    | book |
                    | pen  |

                  Examples: Large
                    | item  |
                    | piano |
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        GherkinGlueSnapshot glue = GherkinGlueSnapshot.builder(
                GherkinVocabulary.builder().tagTypes(List.of(RETRY)).build()).build();
        ExtensionTestUtil.maskExtensions(GherkinGlueContributor.EP_NAME, List.of(new GherkinGlueContributor() {
            @Override
            public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
                return glue;
            }

            @Override
            public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
                return ModificationTracker.NEVER_CHANGED;
            }
        }), getTestRootDisposable());
        myFixture.configureByText("shop.feature", SHOP);
    }

    public void testEveryHoverHasTheOneLayout() {
        for (String at : List.of("Feature: Shop", "Background:", "Scenario: Browse", "Rule: Cart",
                "Scenario Outline", "Examples: Small", "@retry", "<item>", "| item |")) {
            HoverDocs hover = hover(at, at.startsWith("| ") ? 2 : 1);
            assertTrue(at + ": a definition", hover.html().contains("class='definition'")
                    || hover.html().contains("class=\"definition\""));
            assertTrue(at + ": a location line at the bottom", hover.html().contains(DocumentationMarkup.CLASS_BOTTOM));
            assertTrue(at + ": a title", !hover.title().isBlank());
            assertNotNull(at + ": a one-line hint", hover.hint());
        }
    }

    public void testAFeatureSaysWhatItHolds() {
        String text = hover("Feature: Shop", 1).text();

        assertTrue(text, text.startsWith("Feature: Shop\nPeople buy things.\n"));
        assertTrue(text, text.contains("Scenarios:\n2 scenarios, in 1 rule\n"));
        assertTrue(text, text.contains("Background:\nBackground:\nGiven a shop\n"));
        assertTrue(text, text.contains("Tags:\n@retry — Runs a failed scenario again.\n"));
    }

    public void testARuleABackgroundAndAnExamplesAreDocumentedToo() {
        assertTrue(hover("Rule: Cart", 1).text(), hover("Rule: Cart", 1).text().contains("Scenarios:\n1 scenario\n"));

        String background = hover("Background:", 1).text();
        assertTrue(background, background.contains("Steps:\nGiven a shop\n"));
        assertTrue(background, background.contains("Runs before:\n2 scenarios\n"));

        String examples = hover("Examples: Small", 1).text();
        assertTrue(examples, examples.contains("Runs:\nRuns the outline 2 times\n"));
        assertTrue(examples, examples.contains("Columns:\n<item>\n"));
        assertTrue("its location is its outline's: " + examples,
                examples.endsWith("Feature: Shop › Rule: Cart › Scenario Outline: Add <item> shop.feature\n"));
    }

    public void testAColumnListsItsValuesAndTheStepsReadingIt() {
        String text = hover("<item>", 1).text();

        assertTrue(text, text.startsWith("<item>\n"));
        assertTrue(text, text.contains("Values:\nbook, pen, piano\n"));
        assertTrue(text, text.contains("Read by:\nGiven I add <item>\nThen the cart has <item>\n"));
    }

    public void testATagSaysWhatItDoesItsAttributesAndWhereItMayGo() {
        String text = hover("@retry", 1).text();

        assertTrue(text, text.startsWith("@retry\nRuns a failed scenario again. Up to its attempts.\n"));
        assertTrue(text, text.contains("Attributes:\nattempts: int = 3\n"));
        assertTrue(text, text.contains("Applies to:\nFeature, Scenario\n"));
    }

    public void testLinksLeadToTheDocumentationOfWhatTheyName() {
        HoverDocs outline = hover("Scenario Outline", 1);

        assertEquals("the location line leads to the Rule", "Rule: Cart", outline.follow("Rule: Cart").title());
        assertEquals("and to the Feature", "Feature: Shop", outline.follow("Feature: Shop").title());
        assertEquals("an Examples part leads to its Examples", "Examples: Small",
                outline.follow("Examples 'Small'").title());
        assertEquals("a Background step leads to the step", "Given a cart", outline.follow("Given a cart").title());
        assertEquals("a column's step leads to the step", "Then the cart has <item>",
                hover("<item>", 1).follow("Then the cart has <item>").title());
        assertEquals("a <column> leads to its column, as Ctrl+click does", "<item>",
                hover("<item>", 1).follow("item").title());
    }

    public void testCodeIsColoredAsTheEditorColorsIt() {
        String html = hover("Scenario Outline", 1).html();
        String definition = html.substring(0, html.indexOf("</pre>"));

        assertTrue("the keyword is a styled span: " + definition, definition.contains("<span style="));
        assertTrue("text a feature writes is escaped, never markup: " + definition,
                definition.contains("&lt;item&gt;") && !definition.contains("<item>"));
    }

    public void testTheHoverNamesItsSubjectWithItsIconAndLeadsToItsText() {
        HoverDocs scenario = hover("Scenario: Browse", 1);

        assertSame(AllIcons.Nodes.Method, ReadAction.compute(() -> scenario.target().computePresentation().getIcon()));
        assertEquals("shop.feature", ReadAction.compute(
                () -> scenario.target().computePresentation().getLocationText()));
        OpenFileDescriptor source = (OpenFileDescriptor) scenario.target().getNavigatable();
        assertNotNull("Edit Source leads to the header", source);
        assertEquals(SHOP.indexOf("Scenario: Browse"), source.getOffset());
    }

    public void testJumpToSourceGoesToTheDeclarationDocumented() {
        assertEquals("a header is its own declaration", "shop.feature:Scenario: Browse",
                hover("Scenario: Browse", 1).jumpToSource(getProject()));
        assertEquals("a <column> goes to its Examples column, where Ctrl+click goes", "shop.feature:item |",
                hover("I add <item>", 7).jumpToSource(getProject()));
        assertNull("a step nothing matches has no source to go to", hover("Given a page", 1).jumpToSource(getProject()));
    }

    public void testNothingIsDocumentedBetweenElements() {
        assertNull("a description is no element", HoverDocs.atOrNull(myFixture, SHOP.indexOf("buy things")));
    }

    /** @return the hover at {@code delta} characters into the first {@code text} of the file */
    private HoverDocs hover(String text, int delta) {
        int at = SHOP.indexOf(text);
        assertTrue(text, at >= 0);
        return HoverDocs.at(myFixture, at + delta);
    }
}
