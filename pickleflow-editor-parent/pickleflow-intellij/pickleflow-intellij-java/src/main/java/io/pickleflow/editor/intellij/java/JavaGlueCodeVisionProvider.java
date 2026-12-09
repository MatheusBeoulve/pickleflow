package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering;
import com.intellij.codeInsight.hints.codeVision.ReferencesCodeVisionProvider;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Shows, above a step definition, how many feature steps it matches, and above a {@code @Meta} type, how many tags
 * name it; clicking shows them. Java's own usage count leaves glue out, as glue is used implicitly.
 *
 * <p>It belongs to the Usages group of Code Vision, so the same setting turns both off. A declaration nothing in a
 * feature uses shows nothing: the unused step definition inspection reports it.</p>
 */
public final class JavaGlueCodeVisionProvider extends ReferencesCodeVisionProvider {

    /** This provider's id. */
    public static final String ID = "pickleflow.feature.usages";

    /** The id of Java's own usage count, which this one follows. */
    private static final String JAVA_REFERENCES = "java.references";

    @Override
    public boolean acceptsFile(@NotNull PsiFile file) {
        return file instanceof PsiJavaFile;
    }

    @Override
    public boolean acceptsElement(@NotNull PsiElement element) {
        if (element instanceof PsiMethod method) {
            return JavaGlueDeclarations.isStepDefinition(method);
        }
        return element instanceof PsiClass psiClass && JavaGlueDeclarations.isMetaAnnotation(psiClass);
    }

    @Override
    public @Nullable String getHint(@NotNull PsiElement element, @NotNull PsiFile file) {
        int[] count = {0};
        element.getProject().getService(GherkinFeatureUsages.class).processReferences(element,
                GlobalSearchScope.projectScope(element.getProject()),
                reference -> {
                    count[0]++;
                    return true;
                });
        if (count[0] == 0) {
            return null;
        }
        return element instanceof PsiMethod
                ? PickleFlowJavaBundle.message("code.vision.steps", count[0])
                : PickleFlowJavaBundle.message("code.vision.tags", count[0]);
    }

    @Override
    public @NotNull String getId() {
        return ID;
    }

    @Override
    public @NotNull String getName() {
        return PickleFlowJavaBundle.message("code.vision.name");
    }

    @Override
    public @NotNull List<CodeVisionRelativeOrdering> getRelativeOrderings() {
        return List.of(new CodeVisionRelativeOrdering.CodeVisionRelativeOrderingAfter(JAVA_REFERENCES));
    }
}
