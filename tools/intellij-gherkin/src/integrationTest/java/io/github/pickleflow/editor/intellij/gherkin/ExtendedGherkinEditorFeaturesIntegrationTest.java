package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.template.TemplateManager;
import com.intellij.navigation.NavigationItem;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.indexing.FindSymbolParameters;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.spellchecker.inspections.Splitter;
import com.intellij.spellchecker.tokenizer.TokenConsumer;
import com.intellij.spellchecker.tokenizer.Tokenizer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.IncorrectOperationException;
import com.intellij.util.ProcessingContext;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.github.pickleflow.editor.intellij.gherkin.query.TagQuery;

import java.util.ArrayList;
import java.util.List;

/**
 * Verifies the Extended Gherkin editor features: brace matching, typed DocString/table handling, breadcrumbs,
 * spellchecker prose tokenization, table/outline intentions, live templates, project query search, and Go to
 * Symbol.
 */
public class ExtendedGherkinEditorFeaturesIntegrationTest extends BasePlatformTestCase {

    public void testStepsAndTagsArePresentedByFeatureAndScenario() {
        PsiFile file = myFixture.configureByText("store.feature", """
                # extended: true
                Feature: Store
                  Rule: Cart
                    @Retry(maxAttempts = 2)
                    Scenario: Checkout
                      Given ready
                        | a |
                """);
        var step = PsiTreeUtil.findChildOfType(file, ExtendedGherkinStepElement.class);
        assertNotNull(step);
        assertEquals("Given ready", step.getPresentation().getPresentableText());
        assertEquals("Store › Cart › Checkout · store.feature", step.getPresentation().getLocationString());

        var tag = PsiTreeUtil.findChildOfType(file, ExtendedGherkinTagElement.class);
        assertNotNull(tag);
        String location = tag.getPresentation().getLocationString();
        assertNotNull(location);
        assertTrue(location.startsWith("Store › Cart"));
    }

    public void testBraceMatcherAndBreadcrumbs() {
        PsiFile file = myFixture.configureByText("store.feature", """
                # extended: true
                Feature: Store
                  Rule: Cart
                    @Retry(maxAttempts = 2)
                    Scenario: Checkout
                      Given ready
                """);
        ExtendedGherkinBraceMatcher matcher = new ExtendedGherkinBraceMatcher();
        assertEquals(3, matcher.getPairs().length);

        ExtendedGherkinBreadcrumbsProvider breadcrumbs = new ExtendedGherkinBreadcrumbsProvider();
        List<String> infos = new ArrayList<>();
        for (ExtendedGherkinElement element : PsiTreeUtil.findChildrenOfType(file, ExtendedGherkinElement.class)) {
            if (breadcrumbs.acceptElement(element)) {
                infos.add(breadcrumbs.getElementInfo(element));
            }
        }
        assertEquals(List.of("Feature: Store", "Rule: Cart", "Scenario: Checkout"), infos);
    }

    public void testTypedHandlerAutoClosesDocStringAndAlignsTable() {
        myFixture.configureByText("doc.feature", """
                Feature: Doc
                  Scenario: Typed
                    Given payload:
                      <caret>
                """);
        myFixture.type("\"\"\"");
        String afterQuote = myFixture.getEditor().getDocument().getText();
        assertTrue(afterQuote.contains("      \"\"\"\n      \n      \"\"\""));

        myFixture.configureByText("table.feature", """
                Feature: Tab
                  Scenario: Format
                    Given users:
                      | name | age |
                      | Alice | 3<caret>
                """);
        myFixture.type("|");
        String afterPipe = myFixture.getEditor().getDocument().getText();
        assertTrue(afterPipe.contains("| Alice | 3   |"));
    }

    public void testSpellcheckerTokenizesOnlyNaturalProse() {
        PsiFile file = myFixture.configureByText("spell.feature", """
                # extended: true
                @CustomMetaTag(maxAttempts = 2)
                Feature: Online Store
                  # Regular prose comment
                  Scenario Outline: Buy <productName> <qty>
                    Given user selects <qty>
                """);
        ExtendedGherkinSpellcheckingStrategy strategy = new ExtendedGherkinSpellcheckingStrategy();
        List<String> tokenized = new ArrayList<>();
        PsiTreeUtil.processElements(file, element -> {
            if (element.getFirstChild() == null || element instanceof PsiComment) {
                @SuppressWarnings("unchecked")
                Tokenizer<PsiElement> tokenizer = (Tokenizer<PsiElement>) strategy.getTokenizer(element);
                tokenizer.tokenize(element, new TokenConsumer() {
                    @Override
                    public void consumeToken(PsiElement el, String text, boolean useRename, int offset,
                                             TextRange rangeToCheck, Splitter splitter) {
                        tokenized.add(rangeToCheck.substring(text));
                    }
                });
            }
            return true;
        });

        assertTrue(tokenized.contains("Online Store"));
        assertTrue(tokenized.contains("Regular prose comment"));
        assertFalse(tokenized.stream().anyMatch(s -> s.contains("CustomMetaTag")
                || s.contains("productName") || s.contains("<qty>")));
    }

    public void testIntentionsFormatInsertRowConvertOutlineAndRenameColumn() {
        myFixture.configureByText("ops.feature", """
                Feature: Ops
                  Scenario: Flow
                    Given table:
                      | col1 | col2 |
                      | longvalue<caret> | 1 |
                """);
        InsertTableRowIntention insertRow = new InsertTableRowIntention();
        assertTrue(insertRow.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
        WriteCommandAction.runWriteCommandAction(getProject(), () ->
                insertRow.invoke(getProject(), myFixture.getEditor(), myFixture.getFile()));
        assertTrue(myFixture.getEditor().getDocument().getText().contains("|  |  |"));

        FormatTableIntention format = new FormatTableIntention();
        assertTrue(format.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
        WriteCommandAction.runWriteCommandAction(getProject(), () ->
                format.invoke(getProject(), myFixture.getEditor(), myFixture.getFile()));
        assertTrue(myFixture.getEditor().getDocument().getText().contains("| col1      | col2 |"));

        ConvertToScenarioOutlineIntention convert = new ConvertToScenarioOutlineIntention();
        assertTrue(convert.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()));
        WriteCommandAction.runWriteCommandAction(getProject(), () ->
                convert.invoke(getProject(), myFixture.getEditor(), myFixture.getFile()));
        String converted = myFixture.getEditor().getDocument().getText();
        assertTrue(converted.contains("Scenario Outline: Flow"));
        assertTrue(converted.contains("Examples:"));

        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        PsiElement column = myFixture.getFile().findElementAt(converted.indexOf("| value |") + 2);
        assertNotNull(column);
        myFixture.renameElement(column, "item");
        assertTrue(myFixture.getEditor().getDocument().getText().contains("| item |"));
    }

    public void testRenamingAColumnRenamesItInEveryExamplesTableOfItsOutline() {
        String feature = """
                Feature: Cart
                  Scenario Outline: Pay <qty>
                    Given <qty> books

                    Examples: A
                      | qty |
                      | 1   |

                    Examples: B
                      | qty |
                      | 2   |
                """;
        for (String from : new String[] {"Examples: A", "Examples: B", "Given <"}) {
            myFixture.configureByText("rename.feature", feature);
            int header = feature.indexOf("| qty |", feature.indexOf(from)) + 2;
            int at = from.startsWith("Given") ? feature.indexOf("<qty>", feature.indexOf(from) - 1) + 1 : header;
            myFixture.getEditor().getCaretModel().moveToOffset(at);
            myFixture.renameElementAtCaret("count");
            assertEquals("renamed from " + from, feature.replace("qty", "count"),
                    myFixture.getEditor().getDocument().getText());
        }
    }

    public void testAColumnIsNotRenamedToWhatBreaksItsTable() {
        myFixture.configureByText("rename.feature", """
                Feature: Cart
                  Scenario Outline: Pay
                    Given <qty> books

                    Examples:
                      | qty |
                      | 1   |
                """);
        PsiElement column = myFixture.getFile().findElementAt(myFixture.getFile().getText().indexOf("| qty |") + 2);
        assertNotNull(column);
        for (String name : new String[] {"a|b", "<a>", " ", "a\nb"}) {
            assertFalse(name, new OutlineColumnRenameValidator().isInputValid(name, column, new ProcessingContext()));
            assertThrows(IncorrectOperationException.class,
                    () -> ((ExtendedGherkinColumnElement) column).setName(name));
        }
        assertTrue(new OutlineColumnRenameValidator().isInputValid("count", column, new ProcessingContext()));
    }

    public void testTagQueryToolWindowSearchMatchesAcrossProjectFiles() {
        myFixture.addFileToProject("a.feature", """
                Feature: One
                  @smoke
                  Scenario: First match
                    Given ok
                """);
        myFixture.addFileToProject("b.feature", """
                Feature: Two
                  @regression
                  Scenario: Ignored
                    Given ok
                """);

        List<TagQuery.Hit> hits = TagQuery.run(getProject(), "@smoke").hits();
        assertEquals(1, hits.size());
        assertEquals("First match", hits.get(0).target().name());
        assertNotNull(TemplateManager.getInstance(getProject()));
    }

    public void testGoToSymbolFindsNamedNodesAndEachTagWhereTheyAre() {
        myFixture.addFileToProject("checkout.feature", """
                # extended: true
                Feature: Checkout
                  Rule: Cards
                    @smoke
                    Scenario Outline: Pay by card
                      Given ready
                      Examples: Visa
                        | a |
                        | 1 |
                  Background:
                    Given ready
                """);
        myFixture.addFileToProject("returns.feature", """
                # extended: true
                @smoke
                Feature: Returns
                  Scenario: Pay by card
                    Given ready
                """);
        ExtendedGherkinSymbolContributor contributor = new ExtendedGherkinSymbolContributor();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(getProject());

        List<String> names = new ArrayList<>();
        contributor.processNames(names::add, scope, null);
        assertSameElements(names,
                "Checkout", "Cards", "@smoke", "Pay by card", "Visa", "@smoke", "Returns", "Pay by card");

        assertEquals(List.of(
                        "Pay by card (Checkout › Cards · checkout.feature)",
                        "Pay by card (Returns · returns.feature)"),
                items(contributor, "Pay by card", scope));
        assertEquals(List.of(
                        "@smoke (Checkout › Cards › Pay by card · checkout.feature)",
                        "@smoke (Returns · returns.feature)"),
                items(contributor, "@smoke", scope));

        List<NavigationItem> found = new ArrayList<>();
        contributor.processElementsWithName("Visa", found::add,
                new FindSymbolParameters("Visa", "Visa", scope));
        found.get(0).navigate(true);
        Editor editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(editor);
        VirtualFile opened = FileDocumentManager.getInstance().getFile(editor.getDocument());
        assertNotNull(opened);
        assertEquals("checkout.feature", opened.getName());
        assertTrue(editor.getDocument().getText().startsWith("Visa", editor.getCaretModel().getOffset()));
    }

    private static List<String> items(ExtendedGherkinSymbolContributor contributor, String name,
                                      GlobalSearchScope scope) {
        List<String> items = new ArrayList<>();
        contributor.processElementsWithName(name, item -> {
            var presentation = item.getPresentation();
            assertNotNull(presentation);
            items.add(presentation.getPresentableText() + " (" + presentation.getLocationString() + ")");
            return true;
        }, new FindSymbolParameters(name, name, scope));
        items.sort(null);
        return items;
    }
}
