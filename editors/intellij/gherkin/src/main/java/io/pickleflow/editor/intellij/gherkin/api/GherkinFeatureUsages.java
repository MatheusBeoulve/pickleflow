package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.util.ModificationTracker;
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
     * {@code processor}, in file order, one file per read action. Only the files holding one of {@code words} are
     * looked in, as the word index tells, so a file that cannot refer to {@code target} is not analyzed for it.
     * Requires smart mode.
     *
     * @param target    a glue declaration, such as a step definition method or a {@code @Meta} type
     * @param scope     the feature files to look in; library files are not looked in
     * @param words     words, one of which every feature referring to {@code target} holds, such as a word of a step
     *                  definition's pattern; none when that is not known, to look in every feature file
     * @param processor what to pass the references to; returning {@code false} stops
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    boolean processReferences(@NotNull PsiElement target,
                              @NotNull GlobalSearchScope scope,
                              @NotNull Collection<String> words,
                              @NotNull Processor<? super PsiReference> processor);

    /**
     * Passes each element of the feature files in {@code scope} that refers to {@code target} to {@code processor},
     * once however many of its parts refer to it, with which part of a feature it is: what a person reads as one use
     * of {@code target}. As {@link #processReferences}, it looks only in the files holding one of {@code words}, in file
     * order, one file per read action. Requires smart mode.
     *
     * @param target    a glue declaration, such as a step definition method or a {@code @Meta} type
     * @param scope     the feature files to look in; library files are not looked in
     * @param words     words, one of which every feature referring to {@code target} holds; none to look in every file
     * @param processor what to pass the uses to; returning {@code false} stops
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    boolean processUses(@NotNull PsiElement target,
                        @NotNull GlobalSearchScope scope,
                        @NotNull Collection<String> words,
                        @NotNull Processor<? super GherkinUse> processor);

    /**
     * @return a tracker that changes whenever what this service passes may change: a feature file is edited, added or
     *         removed, the glue changes, or a setting the features are analyzed with does; a value worked out from the
     *         feature files' uses of glue can be kept until it changes
     */
    @NotNull ModificationTracker modificationTracker();

    /**
     * Passes each feature, rule and scenario of the feature files of {@code scope} that {@code hook} wraps when it
     * runs, as the features' glue reads the hook, to {@code processor}, in file order, one file per read action.
     * Requires smart mode.
     *
     * @param hook      a hook's declaration, which {@link GherkinGlueSnapshot#hookResolver()} leads to
     * @param scope     the feature files to look in; library files are not looked in
     * @param processor what to pass the nodes to; returning {@code false} stops
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    boolean processWrapped(@NotNull PsiElement hook,
                           @NotNull GlobalSearchScope scope,
                           @NotNull Processor<? super GherkinWrapped> processor);

    /**
     * Passes each feature, rule and scenario of the feature files of {@code scope} that {@code configurer} configures
     * when it runs, as the features' glue reads the configurer, to {@code processor}, in file order, each once however
     * many of the configurer's bindings select it, one file per read action. Requires smart mode.
     *
     * @param configurer a configurer's declaration, which {@link GherkinGlueSnapshot#configurerResolver()} leads to
     * @param scope      the feature files to look in; library files are not looked in
     * @param processor  what to pass the nodes to; returning {@code false} stops
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    boolean processConfigured(@NotNull PsiElement configurer,
                              @NotNull GlobalSearchScope scope,
                              @NotNull Processor<? super GherkinWrapped> processor);
}
