package io.github.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.navigation.ItemPresentation;
import com.intellij.psi.ContributedReferenceHost;
import com.intellij.psi.PsiReference;
import com.intellij.psi.impl.source.resolve.reference.ReferenceProvidersRegistry;

/**
 * PSI element wrapping a {@code TAG} node so {@code @Meta} tags resolve to their declaring annotation types.
 */
@SuppressWarnings("serial") // ExtendedGherkinElement is Serializable without serialVersionUID
public final class ExtendedGherkinTagElement extends ExtendedGherkinElement implements ContributedReferenceHost {

    public ExtendedGherkinTagElement(ASTNode node) {
        super(node);
    }

    @Override
    public PsiReference[] getReferences() {
        return ReferenceProvidersRegistry.getReferencesFromProviders(this);
    }

    @Override
    public ItemPresentation getPresentation() {
        return new ExtendedGherkinPresentation(this);
    }
}
