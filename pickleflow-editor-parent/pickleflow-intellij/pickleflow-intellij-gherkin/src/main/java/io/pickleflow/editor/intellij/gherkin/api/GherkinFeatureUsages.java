package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.util.Processor;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;

/**
 * The project's feature files, and what in them refers to glue: the project service host-language plugins find
 * usages of their glue through, such as for Find Usages, rename, and gutter navigation. Obtain it with
 * {@code project.getService(GherkinFeatureUsages.class)}.
 *
 * <p>A step refers to the definition it matches, a tag to its {@code @Meta} type, and a tag's attribute to its
 * declaration, as the {@link GherkinGlueSnapshot} resolvers of the feature's glue say. Which feature refers to what
 * is kept per feature file until the file or its glue changes, so asking again is cheap.</p>
 */
public interface GherkinFeatureUsages {

    /**
     * Requires smart mode.
     *
     * @param scope where to look
     * @return the feature files in {@code scope}
     */
    @NotNull Collection<VirtualFile> featureFiles(@NotNull GlobalSearchScope scope);

    /**
     * Passes each reference in the feature files of {@code scope} that resolves to {@code target} to
     * {@code processor}, in file order, one file per read action. Requires smart mode.
     *
     * @param target    a glue declaration, such as a step definition method or a {@code @Meta} type
     * @param scope     the feature files to look in; library files are not looked in
     * @param processor what to pass the references to; returning {@code false} stops
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    boolean processReferences(@NotNull PsiElement target,
                              @NotNull GlobalSearchScope scope,
                              @NotNull Processor<? super PsiReference> processor);
}
