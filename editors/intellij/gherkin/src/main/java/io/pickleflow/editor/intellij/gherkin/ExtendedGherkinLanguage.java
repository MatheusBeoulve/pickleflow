package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.Language;
import org.jetbrains.annotations.NotNull;

/**
 * Extended Gherkin language registered in IntelliJ Platform and backed in-process by {@code pickleflow-gherkin-syntax}.
 */
@SuppressWarnings("serial") // IntelliJ Language is Serializable without serialVersionUID
public final class ExtendedGherkinLanguage extends Language {

    public static final ExtendedGherkinLanguage INSTANCE = new ExtendedGherkinLanguage();

    private ExtendedGherkinLanguage() {
        super("ExtendedGherkin");
    }

    @Override
    public @NotNull String getDisplayName() {
        return "Extended Gherkin";
    }
}
