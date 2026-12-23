package io.github.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.search.LocalSearchScope;
import com.intellij.psi.search.SearchScope;
import com.intellij.psi.tree.IElementType;
import com.intellij.util.IncorrectOperationException;
import io.github.pickleflow.gherkin.syntax.ScenarioOutlines;

/**
 * A cell of an Examples table's header, which declares a column: the {@code <column>} outline parameters of its
 * scenario outline refer to it, so Find Usages, Go to Declaration and rename treat it as the column, named by its text.
 */
@SuppressWarnings("serial") // LeafPsiElement is Serializable without serialVersionUID
public final class ExtendedGherkinColumnElement extends ExtendedGherkinReferenceLeaf implements PsiNamedElement {

    public ExtendedGherkinColumnElement(IElementType type, CharSequence text) {
        super(type, text);
    }

    @Override
    public String getName() {
        return getText().strip();
    }

    @Override
    public PsiElement setName(String name) throws IncorrectOperationException {
        if (!ScenarioOutlines.isColumnName(name)) {
            throw new IncorrectOperationException("Not a column name: " + name);
        }
        return (PsiElement) replaceWithText(name.strip());
    }

    /** A column is used only by its own scenario outline, in its own file. */
    @Override
    public SearchScope getUseScope() {
        return new LocalSearchScope(getContainingFile());
    }
}
