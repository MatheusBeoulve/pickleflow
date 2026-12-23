package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.psi.PsiElement;
import com.intellij.refactoring.rename.RenamePsiElementProcessor;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinColumnElement;

import java.util.Map;

/**
 * Renames an Examples column in every Examples table of its outline: each header naming it follows the one renamed,
 * so the outline's {@code <column>}s keep a column in all of its tables.
 */
public final class OutlineColumnRenameProcessor extends RenamePsiElementProcessor {

    @Override
    public boolean canProcessElement(PsiElement element) {
        return element instanceof ExtendedGherkinColumnElement;
    }

    @Override
    public void prepareRenaming(PsiElement element,
                                String newName,
                                Map<PsiElement, String> allRenames) {
        for (ExtendedGherkinColumnElement column : OutlineReferences.columns((ExtendedGherkinColumnElement) element)) {
            allRenames.putIfAbsent(column, newName);
        }
    }
}
