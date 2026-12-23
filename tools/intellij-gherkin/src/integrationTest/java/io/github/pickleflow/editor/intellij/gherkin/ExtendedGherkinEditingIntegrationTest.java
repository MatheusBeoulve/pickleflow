package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.plugins.IdeaPluginDescriptorImpl;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.ElementManipulators;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.IncorrectOperationException;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.github.pickleflow.gherkin.syntax.QuickFixes;

/**
 * Edits made through the plugin: DocString bodies changed from an injected language, quick fixes, and what the
 * plugin registers for them.
 */
public class ExtendedGherkinEditingIntegrationTest extends BasePlatformTestCase {

    private static final String DOC_STRING_FEATURE = """
            Feature: Payloads
              Scenario: Send
                Given a payload:
                  \"""json
                  {"a": 1}
                  \"""
                Then it is accepted
            """;

    public void testEditingADocStringBodyReplacesOnlyTheBody() {
        PsiFile file = myFixture.configureByText("payload.feature", DOC_STRING_FEATURE);
        ExtendedGherkinDocStringElement host = docString(file);
        TextRange body = ElementManipulators.getValueTextRange(host);
        assertEquals("{\"a\": 1}", body.substring(host.getText()));

        WriteCommandAction.runWriteCommandAction(getProject(), (Runnable) () ->
                ElementManipulators.handleContentChange(host, body, "{\"b\": 2}"));

        assertEquals(DOC_STRING_FEATURE.replace("{\"a\": 1}", "{\"b\": 2}"), file.getText());
    }

    public void testADocStringBodyThatWouldCloseTheDocStringIsRefused() {
        PsiFile file = myFixture.configureByText("payload.feature", DOC_STRING_FEATURE);
        ExtendedGherkinDocStringElement host = docString(file);
        TextRange body = ElementManipulators.getValueTextRange(host);

        try {
            WriteCommandAction.writeCommandAction(getProject()).run(() -> ElementManipulators.handleContentChange(
                    host, body, "{}\n      \"\"\"\n    Then nothing"));
            fail("an edit escaping the DocString must be refused");
        } catch (IncorrectOperationException expected) {
            assertEquals(DOC_STRING_FEATURE, file.getText());
        }
    }

    public void testAQuickFixIsOnlyAvailableOnTheTextItWasComputedFor() {
        PsiFile file = myFixture.configureByText("retry.feature", """
                Feature: Checkout
                  @Retry(max = 2)
                  Scenario: Pay
                    Given a cart
                """);
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(getProject()).analyze(file);
        QuickFixes.Fix fix = analysis.language().diagnostics(analysis.tree()).stream()
                .flatMap(diagnostic -> QuickFixes.forDiagnostic(analysis.language(), analysis.tree(), diagnostic).stream())
                .findFirst()
                .orElseThrow();
        ExtendedGherkinQuickFix action = new ExtendedGherkinQuickFix(file, fix, analysis.tree().text());
        assertTrue(action.isAvailable(getProject(), myFixture.getEditor(), file));

        Document document = myFixture.getEditor().getDocument();
        WriteCommandAction.runWriteCommandAction(getProject(), () -> {
            document.insertString(0, "# edited\n");
            PsiDocumentManager.getInstance(getProject()).commitDocument(document);
        });

        assertFalse(action.isAvailable(getProject(), myFixture.getEditor(), file));
    }

    public void testTheFormatterNotificationGroupIsRegistered() {
        assertNotNull(NotificationGroupManager.getInstance().getNotificationGroup("Extended Gherkin"));
    }

    @SuppressWarnings("UnstableApiUsage") // test-only probe of IDE internals
    public void testThePluginIsIncompatibleWithJetBrainsGherkin() {
        IdeaPluginDescriptorImpl plugin = (IdeaPluginDescriptorImpl) PluginManagerCore.getPlugin(
                PluginId.getId("io.github.pickleflow.gherkin"));
        assertNotNull(plugin);
        assertTrue(plugin.incompatibilities.contains(PluginId.getId("gherkin")));
    }

    private static ExtendedGherkinDocStringElement docString(PsiFile file) {
        ExtendedGherkinDocStringElement host = PsiTreeUtil.findChildOfType(file, ExtendedGherkinDocStringElement.class);
        assertNotNull(host);
        return host;
    }
}
