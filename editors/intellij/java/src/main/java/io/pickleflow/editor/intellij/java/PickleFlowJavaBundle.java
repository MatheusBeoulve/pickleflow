package io.pickleflow.editor.intellij.java;

import com.intellij.DynamicBundle;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.PropertyKey;

/**
 * The texts the PickleFlow for Java plugin shows people, from {@code messages/PickleFlowJavaBundle.properties}.
 */
public final class PickleFlowJavaBundle {

    static final String PATH = "messages.PickleFlowJavaBundle";

    private static final DynamicBundle BUNDLE = new DynamicBundle(PickleFlowJavaBundle.class, PATH);

    private PickleFlowJavaBundle() {}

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
