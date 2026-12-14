package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.lang.documentation.DocumentationMarkup;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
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

    private static final TagType LEGACY = new TagType("demo.Legacy", "legacy", List.of(),
            "Old runner. Kept for compatibility.",
            List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), true, "use @retry", List.of(), List.of());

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

    private final SimpleModificationTracker glueChanged = new SimpleModificationTracker();
    private GherkinGlueSnapshot glue;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        glue = GherkinGlueSnapshot.builder(
                GherkinVocabulary.builder().tagTypes(List.of(RETRY, LEGACY)).build()).build();
        ExtensionTestUtil.maskExtensions(GherkinGlueContributor.EP_NAME, List.of(new GherkinGlueContributor() {
            @Override
            public @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file) {
                return glue;
            }

            @Override
            public @NotNull ModificationTracker modificationTracker(@NotNull Project project) {
                return glueChanged;
            }
        }), getTestRootDisposable());
        myFixture.configureByText("shop.feature", SHOP);
    }

    @SuppressWarnings("UnstableApiUsage") // test-only probe of IDE internals
    public void testEveryHoverHasTheOneLayout() {
        for (String at : List.of("Feature: Shop", "Background:", "Scenario: Browse", "Rule: Cart",
                "Scenario Outline", "Examples: Small", "@retry", "<item>", "| item |")) {
            HoverDocs hover = hover(at, at.startsWith("| ") ? 2 : 1);
            assertTrue(at + ": a definition", hover.html().contains("class='definition'")
                    || hover.html().contains("class=\"definition\""));
            assertTrue(at + ": a location line at the bottom", hover.html().contains(DocumentationMarkup.CLASS_BOTTOM));
            assertFalse(at + ": a title", hover.title().isBlank());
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

    @SuppressWarnings({"UnstableApiUsage", "OverrideOnly"}) // test-only probe of IDE internals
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

    public void testStepDocumentationDoesNotLeakIntoDataTableOrDocString() {
        String text = """
                Feature: Payload
                  Scenario: Send
                    Given a table:
                      | key |
                      | val |
                    And a body:
                      \"""
                      hello
                      \"""
                """;
        myFixture.configureByText("payload.feature", text);

        assertNull("a DataTable header cell has no StepDoc",
                HoverDocs.atOrNull(myFixture, text.indexOf("key")));
        assertNull("a DataTable body cell has no StepDoc",
                HoverDocs.atOrNull(myFixture, text.indexOf("val")));
        assertNull("a DocString body has no StepDoc",
                HoverDocs.atOrNull(myFixture, text.indexOf("hello")));
    }

    public void testBareStepHasNonBlankTitle() {
        String text = """
                Feature: Bare
                  Scenario: Empty step
                    Given\s
                """;
        myFixture.configureByText("bare.feature", text);

        HoverDocs step = HoverDocs.at(myFixture, text.indexOf("Given") + 1);
        assertEquals("Given", step.title());
    }

    public void testPlainTagsAndMissingColumnsProduceNoDeadLinks() {
        assertEquals("a vocabulary-only @Meta tag links to its own TagDoc", "@retry",
                hover("Feature: Shop", 1).follow("@retry").title());

        String text = """
                # extended: true
                @plain
                Feature: Plain
                  Scenario Outline: Run
                    Given I use <missing>
                    Examples:
                      | other |
                      | a     |
                """;
        myFixture.configureByText("plain.feature", text);

        HoverDocs feature = HoverDocs.at(myFixture, text.indexOf("Feature: Plain") + 1);
        assertFalse("plain tag has no link: " + feature.links(), feature.links().contains("@plain"));

        HoverDocs scenario = HoverDocs.at(myFixture, text.indexOf("Scenario Outline: Run") + 1);
        assertFalse("inherited plain tag has no link: " + scenario.links(), scenario.links().contains("@plain"));

        HoverDocs step = HoverDocs.at(myFixture, text.indexOf("Given I use") + 1);
        assertFalse("undeclared <missing> has no link: " + step.links(), step.links().contains("<missing>"));

        HoverDocs missing = HoverDocs.at(myFixture, text.indexOf("<missing>") + 2);
        assertFalse("undeclared <missing> has no Column link: " + missing.links(),
                missing.links().contains("missing"));
    }

    public void testInheritedTagsShowDescriptionAndDeprecationReason() {
        String text = """
                @retry @legacy
                Feature: Shop
                  Scenario: Pay
                    Given ok
                """;
        myFixture.configureByText("inherited.feature", text);

        String scenario = HoverDocs.at(myFixture, text.indexOf("Scenario: Pay") + 1).text();
        assertTrue(scenario, scenario.contains("@retry from Feature 'Shop' — Runs a failed scenario again."));
        assertTrue(scenario, scenario.contains(
                "@legacy from Feature 'Shop' — Old runner. Deprecated: use @retry"));
    }

    public void testTargetEqualityProviderFileGuardAndBadLinkReturnNull() {
        assertEquals("same header target across offsets",
                hover("Scenario: Browse", 1).target(), hover("Scenario: Browse", 9).target());
        assertEquals("same step target across offsets",
                hover("Given a page", 1).target(), hover("Given a page", 8).target());

        FeatureDocTargetProvider provider = new FeatureDocTargetProvider();
        assertNull("PsiFile itself does not resolve offset 0",
                ReadAction.compute(() -> provider.documentationTarget(myFixture.getFile(), null)));

        FeatureDocLinks links = new FeatureDocLinks();
        assertNull("malformed scheme URL returns null",
                ReadAction.compute(() -> links.resolveLink(hover("Scenario: Browse", 1).target(),
                        "pickleflow-feature:bad")));
        assertNull("malformed percent-encoding in hook returns null",
                ReadAction.compute(() -> links.resolveLink(hover("Scenario: Browse", 1).target(),
                        "pickleflow-feature:hook:%ZZ")));
    }

    public void testTagAttributeDefaultsAreFormattedAsTagsWriteThem() {
        TagType config = new TagType("demo.Config", "config", List.of(), "Configures the run.",
                List.of(MetaTarget.FEATURE), false, "", List.of(
                        TagAttribute.of("label", AttributeType.of(AttributeType.Kind.STRING), ""),
                        TagAttribute.of("team", AttributeType.of(AttributeType.Kind.STRING), "core"),
                        TagAttribute.of("grade", AttributeType.of(AttributeType.Kind.CHAR), 'A'),
                        TagAttribute.of("tags", AttributeType.of(AttributeType.Kind.STRING).arrayOf(), List.of("a", "b")),
                        TagAttribute.of("mode", AttributeType.enumOf("Mode", List.of("FAST", "SAFE")), "FAST")),
                List.of());
        withGlue(GherkinGlueSnapshot.builder(GherkinVocabulary.builder().tagTypes(List.of(config)).build()).build());
        String text = """
                # extended: true
                @config
                Feature: Defaults
                  Scenario: One
                    Given ok
                """;
        myFixture.configureByText("defaults.feature", text);

        String doc = HoverDocs.at(myFixture, text.indexOf("@config") + 1).text();
        assertTrue(doc, doc.contains("label: String = \"\""));
        assertTrue(doc, doc.contains("team: String = \"core\""));
        assertTrue(doc, doc.contains("grade: char = 'A'"));
        assertTrue(doc, doc.contains("tags: String[] = [\"a\", \"b\"]"));
        assertTrue(doc, doc.contains("mode: Mode = FAST"));
    }

    public void testAttributeDocumentationRendersInlineCodeInsteadOfBackticks() {
        String text = """
                # extended: true
                @retry(attempts = 2)
                Feature: Retries
                  Scenario: One
                    Given ok
                """;
        myFixture.configureByText("attrs.feature", text);

        HoverDocs attr = HoverDocs.at(myFixture, text.indexOf("attempts") + 1);
        assertFalse("backticks are rendered as code, not literal: " + attr.text(), attr.text().contains("`"));
        assertTrue(attr.html(), attr.html().contains("<code>3</code>") && attr.html().contains("<code>@retry</code>"));
    }

    public void testUnresolvedHooksRenderWithoutDeadLinksAndCustomPlaceholdersHighlightInPatterns() {
        ParameterTypeSchema color = new ParameterTypeSchema("$color", List.of("red|blue"), 0, "", "String", "");
        StepType paint = new StepType("demo.paint", StepType.Kind.GIVEN, "I paint $color in {a, b}",
                StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "");
        GherkinHook hook = new GherkinHook("demo.Hook.timed", GherkinHook.Wraps.SCENARIO, 0, "", "Hooks.timed");
        withGlue(GherkinGlueSnapshot.builder(GherkinVocabulary.builder()
                        .parameterType(color)
                        .stepTypes(List.of(paint))
                        .build())
                .hooks(List.of(hook))
                .build());
        String text = """
                Feature: Paint
                  Scenario: Run
                    Given I paint red in {a, b}
                """;
        myFixture.configureByText("paint.feature", text);

        HoverDocs scenario = HoverDocs.at(myFixture, text.indexOf("Scenario: Run") + 1);
        assertTrue(scenario.text(), scenario.text().contains("Wrapped by:\nHooks.timed\n"));
        assertFalse("unresolved hook is not a dead link: " + scenario.links(),
                scenario.links().contains("Hooks.timed"));

        HoverDocs step = HoverDocs.at(myFixture, text.indexOf("I paint") + 1);
        String html = step.html();
        String patternRow = html.substring(html.indexOf("Pattern:"), html.indexOf("Values:"));
        assertTrue("custom $color placeholder is styled: " + patternRow,
                patternRow.contains("<span style=") && patternRow.contains(">$color</span>"));
        assertFalse("non-placeholder {a, b} is not styled as a placeholder: " + patternRow,
                patternRow.contains(">{a, b}</span>"));
    }

    public void testFirstSentenceStopsAtWhitespaceOnlyBlankLines() {
        assertEquals("First line", HeaderDoc.firstSentence("First line\n   \nSecond paragraph"));
    }

    private void withGlue(GherkinGlueSnapshot snapshot) {
        this.glue = snapshot;
        glueChanged.incModificationCount();
    }

    /** @return the hover at {@code delta} characters into the first {@code text} of the file */
    private HoverDocs hover(String text, int delta) {
        int at = SHOP.indexOf(text);
        assertTrue(text, at >= 0);
        return HoverDocs.at(myFixture, at + delta);
    }
}
