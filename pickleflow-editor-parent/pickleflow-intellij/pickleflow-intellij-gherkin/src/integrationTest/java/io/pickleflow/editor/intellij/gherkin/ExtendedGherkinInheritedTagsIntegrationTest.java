package io.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.lang.documentation.ide.IdeDocumentationTargetProvider;
import com.intellij.lang.documentation.psi.PsiElementDocumentationTarget;
import com.intellij.ide.structureView.StructureViewTreeElement;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.ExtensionTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueContributor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * A scenario's documentation (where it is, its description, steps, examples, and the tags it has and inherits from its
 * Feature and any Rule); its inherited tags beside it in the Structure view, and nowhere in the editor's text.
 */
public class ExtendedGherkinInheritedTagsIntegrationTest extends BasePlatformTestCase {

    private static final TagType SLOW = new TagType("demo.Slow", "slow", List.of(),
            "Runs only in the nightly build. Takes minutes rather than seconds.",
            List.of(MetaTarget.SCENARIO), false, "", List.of());

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
        GherkinGlueSnapshot glue = new GherkinGlueSnapshot(
                GherkinVocabulary.builder().tagTypes(List.of(SLOW)).build(), id -> null, id -> null);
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
    }

    private static final String STORE = """
            @smoke
            Feature: Store
              Scenario: Before any rule
                Given a step

              @cart
              Rule: Cart
                Scenario: One
                  Given a step

                @slow @smoke
                Scenario: Two
                  Given a step

                Scenario Outline: Three <x>
                  Given a step <x>
                  Examples:
                    | x |
                    | 1 |

              Rule: Untagged
                Example: Four
                  Given a step
            """;

    public void testTheDocumentationOfAScenarioListsItsOwnAndItsInheritedTags() {
        myFixture.configureByText("store.feature", STORE);

        String doc = docAt("Two");

        assertTrue(doc, doc.contains("Scenario: Two"));
        assertTrue("its own tags, one per line: " + doc,
                doc.contains("Tags:") && doc.contains("\n@slow — Runs only in the nightly build.\n@smoke\n"));
        assertTrue("and those it inherits, from where: " + doc,
                doc.contains("Inherited:") && doc.contains("@cart from Rule 'Cart'"));
        assertFalse("not @smoke again, which it has itself: " + doc, doc.contains("@smoke from"));
    }

    public void testAScenarioInARuleInheritsTheFeaturesAndTheRulesTags() {
        myFixture.configureByText("store.feature", STORE);

        String doc = docAt("One");

        assertTrue(doc, doc.contains("@smoke from Feature 'Store'\n@cart from Rule 'Cart'"));
        assertFalse("no own tags to list: " + doc, doc.contains("Tags:"));
    }

    public void testEachRuleGivesOnlyItsOwnScenariosItsTags() {
        myFixture.configureByText("store.feature", STORE);

        assertFalse(docAt("Before any rule").contains("@cart"));
        assertTrue(docAt("Four").contains("@smoke from Feature 'Store'"));
        assertFalse(docAt("Four").contains("@cart"));
        assertTrue("an outline inherits too",
                docAt("Three").contains("@smoke from Feature 'Store'\n@cart from Rule 'Cart'"));
    }

    public void testTheKeywordShowsTheSameDocumentation() {
        myFixture.configureByText("store.feature", STORE);
        int keyword = myFixture.getEditor().getDocument().getText().indexOf("Scenario: One");

        assertEquals(docAt("One"), plain(doc(keyword)));
    }

    public void testCtrlHoverSaysWhatTheScenarioInherits() {
        myFixture.configureByText("store.feature", STORE);

        PsiElementDocumentationTarget target = target(offsetOf("One"));
        assertNotNull("the IDE finds something to document on a scenario's name", target);
        assertEquals("Scenario: One — inherits @smoke @cart", target.computeDocumentationHint());
    }

    public void testTheDocumentationSaysWhereTheScenarioIs() {
        myFixture.configureByText("store.feature", STORE);

        assertTrue(docAt("One"), docAt("One").startsWith("Scenario: One\nFeature 'Store' › Rule 'Cart'\n"));
        assertTrue(docAt("Before any rule"), docAt("Before any rule").startsWith("Scenario: Before any rule\nFeature 'Store'\n"));
    }

    public void testAScenarioWithNoTagsIsDocumentedToo() {
        myFixture.configureByText("plain.feature", """
                Feature: Store
                  Scenario: Plain
                    Given a step
                    Then another
                """);

        String doc = docAt("Plain");
        assertTrue(doc, doc.contains("Steps:\n2 steps"));
        assertFalse(doc, doc.contains("Tags:") || doc.contains("Inherited:"));
    }

    public void testTheDocumentationShowsTheScenariosDescription() {
        myFixture.configureByText("pay.feature", """
                Feature: Store
                  Scenario: Pay
                    A customer pays for what is in the cart,
                    # not shown
                    by card.
                    Given a step
                """);

        assertTrue(docAt("Pay"), docAt("Pay").contains("\nA customer pays for what is in the cart,\nby card.\n"));
    }

    public void testTheDocumentationListsTheBackgroundStepsThatRunFirst() {
        myFixture.configureByText("bg.feature", """
                Feature: Store
                  Background:
                    Given a store

                  Rule: Cart
                    Background:
                      Given a cart
                      And an item

                    Scenario: Pay
                      When paying
                """);

        assertTrue(docAt("Pay"), docAt("Pay").contains("Steps:\n1 step, after 3 Background steps from the Feature and "
                + "the Rule:\nGiven a store\nGiven a cart\nAnd an item"));
    }

    public void testTheDocumentationOfAnOutlineSaysHowManyTimesItRuns() {
        myFixture.configureByText("outline.feature", """
                Feature: Store
                  Scenario Outline: Pay <amount>
                    Given a payment of <amount>

                    Examples: Small
                      | amount |
                      | 1      |
                      | 2      |

                    Examples: Large
                      | amount |
                      | 1000   |
                """);

        assertTrue(docAt("Pay"), docAt("Pay").contains(
                "Examples:\nRuns 3 times, once per Examples row: 2 from Examples 'Small', 1 from Examples 'Large'"));
    }

    public void testTheStructureViewShowsEachScenariosInheritedTagsBesideIt() {
        PsiFile file = myFixture.configureByText("store.feature", STORE);

        List<String> scenarios = new ArrayList<>();
        collect(structureRoot(file), scenarios);

        assertEquals(List.of(
                "Scenario: Before any rule  [@smoke]",
                "Scenario: One  [@smoke @cart]",
                "Scenario: Two  [@cart]",
                "Scenario Outline: Three <x>  [@smoke @cart]",
                "Example: Four  [@smoke]"), scenarios);
    }

    public void testTheEditorShowsNoInheritedTags() {
        myFixture.configureByText("store.feature", STORE);
        myFixture.doHighlighting();
        int length = myFixture.getEditor().getDocument().getTextLength();

        List<Inlay<?>> inlays = new ArrayList<>(myFixture.getEditor().getInlayModel()
                .getBlockElementsInRange(0, length));
        inlays.addAll(myFixture.getEditor().getInlayModel().getInlineElementsInRange(0, length));
        assertEquals(List.of(), inlays);
    }

    /** The documentation of a scenario as its popup reads: its text, a line for each line or section header. */
    private String docAt(String scenarioName) {
        String doc = doc(offsetOf(scenarioName));
        assertNotNull("documentation for " + scenarioName, doc);
        return plain(doc);
    }

    /**
     * The documentation at {@code offset} as the IDE gets it: the target it finds there, titled as its popup is, and
     * that target's documentation; or {@code null} when it finds none.
     */
    private String doc(int offset) {
        PsiElementDocumentationTarget target = target(offset);
        if (target == null) {
            return null;
        }
        assertFalse("the popup has a title", target.computePresentation().getPresentableText().isBlank());
        return new ExtendedGherkinDocumentationProvider().generateDoc(target.getTargetElement(), leafAt(offset));
    }

    private PsiElementDocumentationTarget target(int offset) {
        List<? extends DocumentationTarget> targets = IdeDocumentationTargetProvider.getInstance(getProject())
                .documentationTargets(myFixture.getEditor(), myFixture.getFile(), offset);
        if (targets.isEmpty()) {
            return null;
        }
        assertEquals(1, targets.size());
        return assertInstanceOf(targets.get(0), PsiElementDocumentationTarget.class);
    }

    private int offsetOf(String scenarioName) {
        String text = myFixture.getEditor().getDocument().getText();
        int at = text.indexOf(": " + scenarioName);
        assertTrue(scenarioName, at >= 0);
        return at + 2;
    }

    private PsiElement leafAt(int offset) {
        PsiElement leaf = myFixture.getFile().findElementAt(offset);
        assertNotNull(leaf);
        return leaf;
    }

    private static String plain(String html) {
        String text = html.replaceAll("(?i)<br/?>|</(div|p|td|tr)>", "\n").replaceAll("<[^>]+>", "")
                .replace("&#39;", "'").replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&amp;", "&");
        return text.replaceAll("[ \t]*\n[ \t]*", "\n").replaceAll("\n{2,}", "\n").strip() + "\n";
    }

    private static TreeElement structureRoot(PsiFile file) {
        StructureViewBuilder builder = new ExtendedGherkinStructureViewFactory().getStructureViewBuilder(file);
        assertInstanceOf(builder, TreeBasedStructureViewBuilder.class);
        return ((TreeBasedStructureViewBuilder) builder).createStructureViewModel(null).getRoot();
    }

    /** Each scenario's text, and its location text in brackets. */
    private static void collect(TreeElement element, List<String> scenarios) {
        for (TreeElement child : element.getChildren()) {
            ItemPresentation presentation = child.getPresentation();
            String text = presentation.getPresentableText();
            if (text != null && (text.startsWith("Scenario") || text.startsWith("Example:"))) {
                scenarios.add(text + "  [" + presentation.getLocationString() + "]");
            }
            if (child instanceof StructureViewTreeElement) {
                collect(child, scenarios);
            }
        }
    }
}
