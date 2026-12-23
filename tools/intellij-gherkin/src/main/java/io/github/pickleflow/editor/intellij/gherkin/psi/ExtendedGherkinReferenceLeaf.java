package io.github.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.psi.ContributedReferenceHost;
import com.intellij.psi.PsiReference;
import com.intellij.psi.impl.source.resolve.reference.ReferenceProvidersRegistry;
import com.intellij.psi.impl.source.tree.LeafPsiElement;
import com.intellij.psi.tree.IElementType;

/**
 * A token that may refer to something, such as a scenario's name, which may hold {@code <column>} outline parameters:
 * its references are the ones contributed to it.
 */
@SuppressWarnings("serial") // LeafPsiElement is Serializable without serialVersionUID
public class ExtendedGherkinReferenceLeaf extends LeafPsiElement implements ContributedReferenceHost {

    public ExtendedGherkinReferenceLeaf(IElementType type, CharSequence text) {
        super(type, text);
    }

    @Override
    public PsiReference[] getReferences() {
        return ReferenceProvidersRegistry.getReferencesFromProviders(this);
    }
}
