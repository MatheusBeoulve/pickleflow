package io.github.pickleflow.intellij.gherkin;

import com.intellij.codeInsight.hints.InlayHintsProviderExtension;
import com.intellij.codeInsight.hints.declarative.InlayHintsProviderFactory;
import com.intellij.codeInsight.hints.declarative.InlayProviderInfo;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.options.Configurable;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.intellij.gherkin.settings.ExtendedGherkinEditorConfigurable;
import io.github.pickleflow.intellij.gherkin.settings.ExtendedGherkinEditorSettings;

import java.util.List;

/**
 * The editor settings on the Extended Gherkin settings page: whether step parameter names are shown and step
 * arguments highlighted, and the highlight's default look.
 */
public class ExtendedGherkinEditorSettingsIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void tearDown() throws Exception {
        try {
            ExtendedGherkinInlayHintsProvider.show(true);
            ExtendedGherkinEditorSettings.getInstance().highlightStepArguments(true);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testBothAreOnByDefault() {
        assertTrue(ExtendedGherkinInlayHintsProvider.shown());
        assertTrue(ExtendedGherkinEditorSettings.getInstance().highlightStepArguments());
    }

    @SuppressWarnings("UnstableApiUsage") // test-only probe of IDE internals
    public void testOnlyStepParameterNamesAreInlayHints() {
        List<String> providers = InlayHintsProviderFactory.Companion
                .getProvidersForLanguage(ExtendedGherkinLanguage.INSTANCE)
                .stream()
                .map(InlayProviderInfo::getProviderId)
                .toList();
        assertEquals("inherited tags are in the documentation and Structure view instead",
                List.of(ExtendedGherkinInlayHintsProvider.PROVIDER_ID), providers);
        assertEmpty("none through the old inlay API",
                InlayHintsProviderExtension.INSTANCE.allForLanguage(ExtendedGherkinLanguage.INSTANCE));
    }

    public void testTheHighlightTakesTheUsersOwnNumberStyle() {
        EditorColorsScheme scheme = EditorColorsManager.getInstance().getGlobalScheme();
        TextAttributes arguments = scheme.getAttributes(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT);

        assertEquals("no style of the plugin's own: the scheme's numbers", DefaultLanguageHighlighterColors.NUMBER,
                ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT.getFallbackAttributeKey());
        assertEquals(scheme.getAttributes(DefaultLanguageHighlighterColors.NUMBER), arguments);
        assertNotNull("which most schemes color", arguments.getForegroundColor());
    }

    public void testTheSettingsPageAppliesAndResets() {
        ExtendedGherkinEditorConfigurable page = new ExtendedGherkinEditorConfigurable();
        try {
            page.createComponent();
            assertEquals("Editor", page.getDisplayName());
            assertFalse(page.isModified());
            assertTrue(page.showParameterNames().isSelected());
            assertTrue(page.highlightArguments().isSelected());

            page.showParameterNames().setSelected(false);
            assertTrue(page.isModified());
            page.showParameterNames().setSelected(true);
            page.highlightArguments().setSelected(false);
            assertTrue(page.isModified());
            page.showParameterNames().setSelected(false);

            page.apply();
            assertFalse(page.isModified());
            assertFalse(ExtendedGherkinInlayHintsProvider.shown());
            assertFalse(ExtendedGherkinEditorSettings.getInstance().highlightStepArguments());

            ExtendedGherkinInlayHintsProvider.show(true);
            ExtendedGherkinEditorSettings.getInstance().highlightStepArguments(true);
            assertTrue("changed elsewhere, such as under Editor | Inlay Hints", page.isModified());
            page.reset();
            assertFalse(page.isModified());
            assertTrue(page.showParameterNames().isSelected());
            assertTrue(page.highlightArguments().isSelected());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testIsRegisteredUnderPickleFlow() {
        assertTrue(Configurable.APPLICATION_CONFIGURABLE.getExtensionList().stream()
                .anyMatch(ep -> "io.github.pickleflow.gherkin.settings.editor".equals(ep.id)
                        && "io.github.pickleflow.gherkin.settings".equals(ep.parentId)));
    }
}
