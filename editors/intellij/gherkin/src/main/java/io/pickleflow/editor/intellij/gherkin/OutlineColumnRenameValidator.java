package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.project.Project;
import com.intellij.patterns.ElementPattern;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.refactoring.rename.RenameInputValidatorEx;
import com.intellij.util.ProcessingContext;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Accepts as an Examples column's new name only one that keeps its header cell and {@code <column>}s whole. */
public final class OutlineColumnRenameValidator implements RenameInputValidatorEx {

    @Override
    public @NotNull ElementPattern<? extends PsiElement> getPattern() {
        return PlatformPatterns.psiElement(ExtendedGherkinColumnElement.class);
    }

    @Override
    public boolean isInputValid(@NotNull String newName, @NotNull PsiElement element,
                                @NotNull ProcessingContext context) {
        return ScenarioOutlines.isColumnName(newName);
    }

    @Override
    public @Nullable String getErrorMessage(@NotNull String newName, @NotNull Project project) {
        return ScenarioOutlines.isColumnName(newName) ? null
                : ExtendedGherkinBundle.message("rename.outline.column.invalid", newName);
    }
}
