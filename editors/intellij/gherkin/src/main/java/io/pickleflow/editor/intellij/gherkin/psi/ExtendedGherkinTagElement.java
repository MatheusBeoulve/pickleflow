package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.navigation.ItemPresentation;
import com.intellij.psi.ContributedReferenceHost;
import com.intellij.psi.PsiReference;
import com.intellij.psi.impl.source.resolve.reference.ReferenceProvidersRegistry;
import org.jetbrains.annotations.NotNull;

/**
 * PSI element wrapping a {@code TAG} node so {@code @Meta} tags resolve to their declaring annotation types.
 */
@SuppressWarnings("serial") // ExtendedGherkinElement is Serializable without serialVersionUID
public final class ExtendedGherkinTagElement extends ExtendedGherkinElement implements ContributedReferenceHost {

    public ExtendedGherkinTagElement(@NotNull ASTNode node) {
        super(node);
    }

    @Override
    public PsiReference @NotNull [] getReferences() {
        return ReferenceProvidersRegistry.getReferencesFromProviders(this);
    }

    @Override
    public @NotNull ItemPresentation getPresentation() {
        return new ExtendedGherkinPresentation(this);
    }
}
