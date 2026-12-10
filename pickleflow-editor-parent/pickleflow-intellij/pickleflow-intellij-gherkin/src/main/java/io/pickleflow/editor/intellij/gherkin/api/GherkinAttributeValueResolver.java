package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Finds the declaration of a constant a tag gives one of its attributes, such as the enum constant {@code FAST} in
 * {@code @Retry(mode = FAST)}.
 */
@FunctionalInterface
public interface GherkinAttributeValueResolver {

    /**
     * @param tagTypeId the {@code TagType.id()} of the tag
     * @param attribute the attribute's name, as the tag writes it, or its path in an object the tag gives, such as
     *                  {@code window.mode}
     * @param value     the constant, as the tag writes it
     * @return its navigating {@link PsiElement}, or {@code null}
     */
    @Nullable PsiElement resolve(@NotNull String tagTypeId, @NotNull String attribute, @NotNull String value);
}
