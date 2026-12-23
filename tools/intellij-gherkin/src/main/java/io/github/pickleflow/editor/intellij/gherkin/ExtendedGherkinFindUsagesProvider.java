package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.findUsages.FindUsagesProvider;
import com.intellij.psi.PsiElement;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import org.jetbrains.annotations.Nls;
import org.jspecify.annotations.Nullable;

/** Finds the uses of what a feature declares: an Examples column, used by its outline's {@code <column>}s. */
public final class ExtendedGherkinFindUsagesProvider implements FindUsagesProvider {

    @Override
    public boolean canFindUsagesFor(PsiElement element) {
        return element instanceof ExtendedGherkinColumnElement;
    }

    @Override
    public @Nullable String getHelpId(PsiElement element) {
        return null;
    }

    @Override
    public @Nls String getType(PsiElement element) {
        return ExtendedGherkinBundle.message("find.usages.column");
    }

    @Override
    public @Nls String getDescriptiveName(PsiElement element) {
        return element instanceof ExtendedGherkinColumnElement column ? column.getName() : "";
    }

    @Override
    public @Nls String getNodeText(PsiElement element, boolean useFullName) {
        return getDescriptiveName(element);
    }
}
