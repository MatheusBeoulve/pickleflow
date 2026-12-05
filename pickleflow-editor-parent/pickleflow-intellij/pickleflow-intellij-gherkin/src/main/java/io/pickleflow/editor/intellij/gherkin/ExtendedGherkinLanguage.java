package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.Language;

/**
 * Extended Gherkin language registered in IntelliJ Platform and backed in-process by {@code pickleflow-gherkin-syntax}.
 */
public final class ExtendedGherkinLanguage extends Language {

    public static final ExtendedGherkinLanguage INSTANCE = new ExtendedGherkinLanguage();

    private ExtendedGherkinLanguage() {
        super("ExtendedGherkin");
    }

    @Override
    public String getDisplayName() {
        return "Extended Gherkin";
    }
}
