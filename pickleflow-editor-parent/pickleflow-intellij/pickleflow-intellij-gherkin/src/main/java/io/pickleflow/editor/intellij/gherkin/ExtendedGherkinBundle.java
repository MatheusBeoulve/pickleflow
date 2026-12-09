package io.pickleflow.editor.intellij.gherkin;

import com.intellij.DynamicBundle;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.PropertyKey;

/**
 * The texts the Extended Gherkin plugin shows people, from {@code messages/ExtendedGherkinBundle.properties}. What the
 * syntax module says about a feature, such as a diagnostic's message, comes worded from there instead.
 */
public final class ExtendedGherkinBundle {

    /** The bundle's resource path, as {@code plugin.xml} names it. */
    public static final String PATH = "messages.ExtendedGherkinBundle";

    private static final DynamicBundle BUNDLE = new DynamicBundle(ExtendedGherkinBundle.class, PATH);

    private ExtendedGherkinBundle() {}

    /**
     * @param key    the text's key
     * @param params the values its placeholders ({@code {0}}, {@code {1}}, ...) take
     * @return the text
     */
    public static @Nls @NotNull String message(@NotNull @PropertyKey(resourceBundle = PATH) String key,
                                               Object... params) {
        return BUNDLE.getMessage(key, params);
    }
}
