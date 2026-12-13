package io.pickleflow.editor.intellij.gherkin;

import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.DocumentationTargetProvider;
import com.intellij.platform.backend.documentation.PsiDocumentationTargetProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Finds what a feature file documents. The IDE asks it first, by offset, for a hover or Quick Documentation in a feature
 * file; and, by element, for an element of a feature file it reaches otherwise, such as the Examples column a
 * {@code <column>} leads to under Ctrl+hover.
 */
public final class FeatureDocTargetProvider implements DocumentationTargetProvider, PsiDocumentationTargetProvider {

    @Override
    public @NotNull List<? extends DocumentationTarget> documentationTargets(@NotNull PsiFile file, int offset) {
        FeatureDocTarget target = FeatureDocTarget.at(file, offset);
        return target == null ? List.of() : List.of(target);
    }

    @Override
    public @Nullable DocumentationTarget documentationTarget(@NotNull PsiElement element,
                                                             @Nullable PsiElement originalElement) {
        if (element instanceof PsiFile) {
            return null;
        }
        return element.getContainingFile() instanceof ExtendedGherkinFile file
                ? FeatureDocTarget.at(file, element.getTextOffset())
                : null;
    }
}
