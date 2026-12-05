package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiReference;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;

import java.util.List;

/**
 * Headless IntelliJ Platform 2024.3 integration tests for {@code pickleflow-intellij-gherkin}.
 */
public class ExtendedGherkinPluginIntegrationTest extends BasePlatformTestCase {

    public void testPsiDiagnosticsQuickFixesCompletionsOutlineFormattingAndInjection() {
        IdeaPluginDescriptor plugin = PluginManagerCore.getPlugin(PluginId.getId("io.pickleflow.intellij.gherkin"));
        assertNotNull(plugin);

        // 1. Diagnostics: OUTLINE_WITHOUT_EXAMPLES warning & DOCSTRING_INVALID error (broken JSON)
        PsiFile broken = myFixture.configureByText("broken.feature", """
                Feature: Checkout
                  @Retry(max = 2)
                  Scenario Outline: Draft <kind>
                    Given something:
                      \"\"\"json
                      {"broken": [1}
                      \"\"\"
                """);
        assertTrue(broken instanceof ExtendedGherkinFile);

        List<HighlightInfo> highlights = myFixture.doHighlighting();
        assertTrue(highlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("has no Examples")));
        assertTrue(highlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.WARNING
                        && h.getDescription() != null
                        && h.getDescription().contains("# extended: true")));
        assertTrue(highlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.ERROR
                        && h.getDescription() != null));

        // 2. QuickFix: Add '# extended: true' header
        List<IntentionAction> fixes = myFixture.getAllQuickFixes();
        IntentionAction addExtended = fixes.stream()
                .filter(a -> a.getText().contains("# extended: true"))
                .findFirst()
                .orElse(null);
        assertNotNull("Expected ADD_EXTENDED_HEADER intention action", addExtended);
        myFixture.launchAction(addExtended);
        assertTrue(broken.getText().startsWith("# extended: true"));

        // 3. XML DocString MultiHost language injection + Outline column PsiReference + StructureView + Formatting
        PsiFile rich = myFixture.configureByText("rich.feature", """
                # extended: true
                Feature: Rich
                  Scenario Outline: Order <sku>
                    Given payload <sku>:
                      \"\"\"xml
                      <order sku="1"/>
                      \"\"\"
                    And compact json:
                      \"\"\"json
                      {"a":1,"b":2}
                      \"\"\"
                    Examples:
                      | sku |
                      | A   |
                """);

        var hosts = List.copyOf(PsiTreeUtil.findChildrenOfType(rich, ExtendedGherkinDocStringElement.class));
        assertEquals(2, hosts.size());
        ExtendedGherkinDocStringElement xmlHost = hosts.get(0);
        assertEquals("xml", xmlHost.contentType());
        assertTrue(xmlHost.isValidHost());
        List<Pair<PsiElement, TextRange>> injected =
                InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(xmlHost);
        assertNotNull(injected);
        assertEquals(1, injected.size());
        assertEquals("XML", injected.get(0).first.getLanguage().getID());

        // Outline <sku> reference resolves to the Examples header cell
        ExtendedGherkinStepElement firstStep = PsiTreeUtil.findChildOfType(rich, ExtendedGherkinStepElement.class);
        assertNotNull(firstStep);
        PsiElement resolvedCell = null;
        for (PsiReference ref : firstStep.getReferences()) {
            PsiElement target = ref.resolve();
            if (target != null) {
                resolvedCell = target;
                break;
            }
        }
        assertNotNull("Expected <sku> reference to resolve to Examples column", resolvedCell);
        assertEquals("sku", resolvedCell.getText());

        // Structure view
        StructureViewBuilder builder = new ExtendedGherkinStructureViewFactory().getStructureViewBuilder(rich);
        assertTrue(builder instanceof TreeBasedStructureViewBuilder);
        StructureViewModel model = ((TreeBasedStructureViewBuilder) builder)
                .createStructureViewModel(myFixture.getEditor());
        assertEquals(1, model.getRoot().getChildren().length);

        // Code formatting (pretty-prints compact JSON inside DocString)
        WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
                CodeStyleManager.getInstance(getProject()).reformat(rich));
        assertTrue(rich.getText().contains("\"a\": 1"));

        // 4. Completions for outline parameters (<sku>, <qty>)
        myFixture.configureByText("complete.feature", """
                Feature: Comp
                  Scenario Outline: Buy
                    Given <<caret>
                    Examples:
                      | sku | qty |
                      | A   | 1   |
                """);
        myFixture.complete(CompletionType.BASIC);
        List<String> lookups = myFixture.getLookupElementStrings();
        assertNotNull(lookups);
        assertTrue(lookups.contains("<sku>"));
        assertTrue(lookups.contains("<qty>"));

        PsiFile autoCompleted = myFixture.configureByText("auto-complete.feature", """
                Feature: AutoComp
                  Scenario Outline: Buy
                    Given <sk<caret>
                    Examples:
                      | sku | qty |
                      | A   | 1   |
                """);
        myFixture.complete(CompletionType.BASIC);
        assertTrue(autoCompleted.getText().contains("Given <sku>"));
        assertFalse(autoCompleted.getText().contains("Given <<sku>"));
    }
}
