package io.pickleflow.editor.intellij.gherkin;

import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceRegistrar;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinReferenceLeaf;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinTagElement;
import org.jetbrains.annotations.NotNull;

/**
 * Registers soft references on Extended Gherkin steps (to host step definitions), a step's values (to the declared
 * parameter types converting them), a step's DocString and table (to what converts them), {@code <column>} outline
 * parameters (to Examples header cells), {@code @Meta} tags (to tag annotation types), and a tag's attribute names and
 * constants (to their declarations).
 *
 * <p>A value lies within its step's text, whose reference it narrows: the IDE takes the narrowest reference at the
 * caret, so the value leads to its parameter type and the rest of the text to the step definition. A value written as
 * an outline parameter refers to its column only, as its examples give it.</p>
 *
 * <p>Renaming a declaration renames what refers to it as the glue then reads it: a tag takes its type's new name
 * unless it is still written by one of the type's names (an explicit name, an alias), and an attribute takes its
 * declaration's new name, and so does a constant. A step's text, its values, a DocString's content type and a table's
 * header are no names, so renaming their declarations leaves them as they are.</p>
 */
public final class ExtendedGherkinReferenceContributor extends PsiReferenceContributor {

    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(ExtendedGherkinStepElement.class),
                new StepReferences.StepReferenceProvider());
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(ExtendedGherkinTagElement.class),
                new TagReferences.TagReferenceProvider());
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(ExtendedGherkinReferenceLeaf.class),
                new OutlineReferences.LeafReferenceProvider());
    }
}
