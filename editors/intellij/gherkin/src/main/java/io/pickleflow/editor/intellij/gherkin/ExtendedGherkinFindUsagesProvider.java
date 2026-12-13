package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.findUsages.FindUsagesProvider;
import com.intellij.psi.PsiElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Finds the uses of what a feature declares: an Examples column, used by its outline's {@code <column>}s. */
public final class ExtendedGherkinFindUsagesProvider implements FindUsagesProvider {

    @Override
    public boolean canFindUsagesFor(@NotNull PsiElement element) {
        return element instanceof ExtendedGherkinColumnElement;
    }

    @Override
    public @Nullable String getHelpId(@NotNull PsiElement element) {
        return null;
    }

    @Override
    public @Nls @NotNull String getType(@NotNull PsiElement element) {
        return ExtendedGherkinBundle.message("find.usages.column");
    }

    @Override
    public @Nls @NotNull String getDescriptiveName(@NotNull PsiElement element) {
        return element instanceof ExtendedGherkinColumnElement column ? column.getName() : "";
    }

    @Override
    public @Nls @NotNull String getNodeText(@NotNull PsiElement element, boolean useFullName) {
        return getDescriptiveName(element);
    }
}
