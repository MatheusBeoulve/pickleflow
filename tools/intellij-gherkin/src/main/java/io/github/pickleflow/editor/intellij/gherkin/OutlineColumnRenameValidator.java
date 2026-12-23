package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.project.Project;
import com.intellij.patterns.ElementPattern;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.refactoring.rename.RenameInputValidatorEx;
import com.intellij.util.ProcessingContext;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;
import io.github.pickleflow.gherkin.syntax.ScenarioOutlines;
import org.jspecify.annotations.Nullable;

/** Accepts as an Examples column's new name only one that keeps its header cell and {@code <column>}s whole. */
public final class OutlineColumnRenameValidator implements RenameInputValidatorEx {

    @Override
    public ElementPattern<? extends PsiElement> getPattern() {
        return PlatformPatterns.psiElement(ExtendedGherkinColumnElement.class);
    }

    @Override
    public boolean isInputValid(String newName, PsiElement element,
                                ProcessingContext context) {
        return ScenarioOutlines.isColumnName(newName);
    }

    @Override
    public @Nullable String getErrorMessage(String newName, Project project) {
        return ScenarioOutlines.isColumnName(newName) ? null
                : ExtendedGherkinBundle.message("rename.outline.column.invalid", newName);
    }
}
