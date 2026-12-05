package io.pickleflow.editor.intellij;

import com.intellij.lang.Language;

/**
 * Minimal IntelliJ language registration for {@code .feature} files, pairing LSP4IJ with PSI DocString injection.
 */
public final class PickleFlowGherkinLanguage extends Language {

    public static final PickleFlowGherkinLanguage INSTANCE = new PickleFlowGherkinLanguage();

    private PickleFlowGherkinLanguage() {
        super("PickleFlowGherkin");
    }

    @Override
    public String getDisplayName() {
        return "PickleFlow Gherkin";
    }
}
