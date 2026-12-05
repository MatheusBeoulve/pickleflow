package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.lang.ASTNode;
import org.jetbrains.annotations.NotNull;

/**
 * Base PSI element for composite Extended Gherkin syntax nodes.
 */
public class ExtendedGherkinElement extends ASTWrapperPsiElement {

    public ExtendedGherkinElement(@NotNull ASTNode node) {
        super(node);
    }
}
