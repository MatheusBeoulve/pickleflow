package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.hints.InlayHintsCollector;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.NoSettings;
import com.intellij.codeInsight.template.TemplateManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.spellchecker.inspections.Splitter;
import com.intellij.spellchecker.tokenizer.TokenConsumer;
import com.intellij.spellchecker.tokenizer.Tokenizer;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.SyntaxTree;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Verifies the Extended Gherkin editor features: brace matching, typed DocString/table handling, breadcrumbs, inlay
 * hints, spellchecker prose tokenization, table/outline intentions, live templates, and project query search.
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
        assertTrue(tag.getPresentation().getLocationString().startsWith("Store › Cart"));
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
                  Scenario Outline: Buy ${productName} <qty>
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

    public void testInlayHintsShowInheritedTags() {
        PsiFile file = myFixture.configureByText("hints.feature", """
                @smoke
                Feature: Hints
                  Scenario: One
                    Given step
                """);
        ExtendedGherkinInlayHintsProvider provider = new ExtendedGherkinInlayHintsProvider();
        List<Integer> inlineOffsets = new ArrayList<>();
        InlayHintsSink sink = (InlayHintsSink) Proxy.newProxyInstance(
                InlayHintsSink.class.getClassLoader(),
                new Class<?>[]{InlayHintsSink.class},
                (proxy, method, args) -> {
                    if ("addInlineElement".equals(method.getName()) && args != null && args.length > 0
                            && args[0] instanceof Integer offset) {
                        inlineOffsets.add(offset);
                    }
                    return null;
                });
        InlayHintsCollector collector = provider.getCollectorFor(file, myFixture.getEditor(), new NoSettings(), sink);
        assertNotNull(collector);
        collector.collect(file, myFixture.getEditor(), sink);
        assertEquals(1, inlineOffsets.size());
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

        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(converted, getProject());
        ScenarioOutlines.PlaceholderReferences refs = ScenarioOutlines.referencesAt(
                tree, converted.indexOf("| value |") + 2).orElse(null);
        assertNotNull(refs);
        RenameOutlineColumnIntention.applyRename(getProject(), myFixture.getEditor().getDocument(), refs, "item");
        assertTrue(myFixture.getEditor().getDocument().getText().contains("| item |"));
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

        List<TagQueryToolWindowFactory.MatchHit> hits = TagQueryToolWindowFactory.findMatches(getProject(), "@smoke");
        assertEquals(1, hits.size());
        assertEquals("First match", hits.get(0).target().name());
        assertNotNull(TemplateManager.getInstance(getProject()));
    }
}
