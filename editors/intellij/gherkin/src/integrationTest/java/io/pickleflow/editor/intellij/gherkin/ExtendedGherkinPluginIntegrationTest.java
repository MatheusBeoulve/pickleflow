package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.ide.structureView.StructureViewBuilder;
import com.intellij.ide.structureView.StructureViewModel;
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder;
import com.intellij.lang.Language;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.lang.injection.InjectedLanguageManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiErrorElement;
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

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(FeatureInspections.all());
    }

    public void testPsiDiagnosticsQuickFixesCompletionsOutlineFormattingAndInjection() {
        IdeaPluginDescriptor plugin = PluginManagerCore.getPlugin(PluginId.getId("io.pickleflow.gherkin"));
        assertNotNull(plugin);

        // 1. Diagnostics: OUTLINE_WITHOUT_EXAMPLES warning, EXTENDED_SYNTAX_WITHOUT_HEADER warning, and ROW_WIDTH error
        PsiFile broken = myFixture.configureByText("broken.feature", """
                Feature: Checkout
                  @Retry(max = 2)
                  Scenario Outline: Draft <kind>
                    Given something:
                      | col |
                      | a   | b |
                """);
        assertTrue(broken instanceof ExtendedGherkinFile);

        List<HighlightInfo> highlights = myFixture.doHighlighting();
        assertTrue(highlights.stream().anyMatch(h ->
                HighlightSeverity.WARNING.equals(h.getSeverity())
                        && h.getDescription() != null
                        && h.getDescription().contains("has no Examples")));
        assertTrue(highlights.stream().anyMatch(h ->
                HighlightSeverity.WARNING.equals(h.getSeverity())
                        && h.getDescription() != null
                        && h.getDescription().contains("# extended: true")));
        assertTrue(highlights.stream().anyMatch(h ->
                HighlightSeverity.ERROR.equals(h.getSeverity())
                        && h.getDescription() != null
                        && h.getDescription().contains("the table has 1")));

        // 2. QuickFix: Add '# extended: true' header
        List<IntentionAction> fixes = myFixture.getAllQuickFixes();
        IntentionAction addExtended = fixes.stream()
                .filter(a -> a.getText().contains("# extended: true"))
                .findFirst()
                .orElse(null);
        assertNotNull("Expected ADD_EXTENDED_HEADER intention action", addExtended);
        myFixture.launchAction(addExtended);
        assertTrue(broken.getText().startsWith("# extended: true"));

        // 3. XML DocString MultiHost language injection (via DocStringInjection), Outline PsiReference,
        // StructureView, and Formatting
        PsiFile rich = myFixture.configureByText("rich.feature", """
                # extended: true
                Feature: Rich
                  Scenario Outline: Order <sku>
                    Given payload <sku>:
                      \"""xml
                      <order sku="1">
                        <!-- \\"\\"\\" -->
                      </order>
                      \"""
                And misaligned table:
                | a | b |
                | longer | 1 |
                    Examples:
                      | sku |
                      | A   |
                """);

        var hosts = List.copyOf(PsiTreeUtil.findChildrenOfType(rich, ExtendedGherkinDocStringElement.class));
        assertEquals(1, hosts.size());
        ExtendedGherkinDocStringElement xmlHost = hosts.get(0);
        assertEquals("xml", xmlHost.contentType());
        assertTrue(xmlHost.isValidHost());
        List<Pair<PsiElement, TextRange>> injected =
                InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(xmlHost);
        assertNotNull(injected);
        assertEquals(6, injected.size());
        assertEquals(1, injected.stream().map(p -> p.first).distinct().count());
        assertEquals("XML", injected.get(0).first.getLanguage().getID());
        String injectedXml = injected.get(0).first.getText();
        String expectedXml = "<order sku=\"1\">\n  <!-- \"\"\" -->\n</order>";
        var injection = xmlHost.docStringInjection();
        assertNotNull(injection);
        assertEquals(expectedXml, injection.content());
        assertEquals(expectedXml, injectedXml);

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

        // Code formatting (syntax-only: indents step and aligns DataTable columns)
        WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
                CodeStyleManager.getInstance(getProject()).reformat(rich));
        assertTrue(rich.getText().contains("    And misaligned table:"));
        assertTrue(rich.getText().contains("| a      | b |"));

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

        // 5. Auto-indent on Enter using Indentation
        PsiFile indentFile = myFixture.configureByText("indent.feature", "Feature: AutoIndent\n  Scenario: One\n");
        assertEquals("    ", new ExtendedGherkinLineIndentProvider().getLineIndent(
                getProject(), myFixture.getEditor(), ExtendedGherkinLanguage.INSTANCE, indentFile.getTextLength()));

        // 6. JSON DocString masks unquoted expressions & outline parameters while preserving real JSON error checks
        if (Language.findLanguageByID("JSON") != null) {
            PsiFile jsonExpressions = myFixture.configureByText("json-expr.feature", """
                    Feature: JSON Expressions
                      Scenario Outline: Payload
                        When payload:
                          \"""json
                          {"sum": #{1 + 2}, "qty": <qty>, "feature": "#{#feature.name}"}
                          \"""
                        Examples:
                          | qty |
                          | 3   |
                    """);
            ExtendedGherkinDocStringElement exprHost =
                    PsiTreeUtil.findChildOfType(jsonExpressions, ExtendedGherkinDocStringElement.class);
            assertNotNull(exprHost);
            List<Pair<PsiElement, TextRange>> injectedExpr =
                    InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(exprHost);
            assertNotNull(injectedExpr);
            assertFalse(injectedExpr.isEmpty());
            PsiElement validJson = injectedExpr.get(0).first;
            assertEquals("{\"sum\": 0, \"qty\": 0, \"feature\": \"#{#feature.name}\"}", validJson.getText());
            assertTrue(PsiTreeUtil.findChildrenOfType(validJson, PsiErrorElement.class).isEmpty());

            PsiFile brokenJson = myFixture.configureByText("json-broken.feature", """
                    Feature: Broken JSON
                      Scenario: Broken
                        When payload:
                          \"""json
                          { "broken": }
                          \"""
                    """);
            ExtendedGherkinDocStringElement brokenHost =
                    PsiTreeUtil.findChildOfType(brokenJson, ExtendedGherkinDocStringElement.class);
            assertNotNull(brokenHost);
            List<Pair<PsiElement, TextRange>> injectedBroken =
                    InjectedLanguageManager.getInstance(getProject()).getInjectedPsiFiles(brokenHost);
            assertNotNull(injectedBroken);
            assertFalse(injectedBroken.isEmpty());
            assertFalse(PsiTreeUtil.findChildrenOfType(injectedBroken.get(0).first, PsiErrorElement.class).isEmpty());
        }
    }
}
