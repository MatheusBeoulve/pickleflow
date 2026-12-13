package io.pickleflow.editor.intellij.gherkin;

import com.intellij.application.options.IndentOptionsEditor;
import com.intellij.application.options.SmartIndentOptionsEditor;
import com.intellij.lang.Language;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import com.intellij.psi.codeStyle.LanguageCodeStyleSettingsProvider;
import org.jetbrains.annotations.NotNull;

/**
 * Exposes Extended Gherkin indentation and right-margin settings in IntelliJ's Code Style UI.
 */
public final class ExtendedGherkinCodeStyleSettingsProvider extends LanguageCodeStyleSettingsProvider {

    @Override
    public @NotNull Language getLanguage() {
        return ExtendedGherkinLanguage.INSTANCE;
    }

    @Override
    public @NotNull IndentOptionsEditor getIndentOptionsEditor() {
        return new SmartIndentOptionsEditor();
    }

    @Override
    protected void customizeDefaults(@NotNull CommonCodeStyleSettings commonSettings,
                                     @NotNull CommonCodeStyleSettings.IndentOptions indentOptions) {
        indentOptions.INDENT_SIZE = 2;
        indentOptions.CONTINUATION_INDENT_SIZE = 2;
        indentOptions.TAB_SIZE = 2;
        indentOptions.USE_TAB_CHARACTER = false;
    }

    @Override
    public String getCodeSample(@NotNull SettingsType settingsType) {
        return """
                # extended: true
                @Smoke
                Feature: Checkout
                  Scenario: Express order
                    Given a stocked item SKU-1
                      | sku   | qty |
                      | SKU-1 | 2   |
                    Then the order is confirmed
                """;
    }
}
