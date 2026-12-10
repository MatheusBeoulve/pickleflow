package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering;
import com.intellij.codeInsight.hints.codeVision.ReferencesCodeVisionProvider;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.editor.intellij.gherkin.api.GherkinWrapped;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Shows, above a step definition, how many feature steps it matches, above a parameter type, how many values of feature
 * steps it converts, above a table or DocString converter, how many tables and DocStrings it converts, above a hook,
 * what it wraps, above a {@code @Meta} type, how many tags name it, and above a policy, how many tags of the types it is
 * given to; clicking shows them. Java's own usage count
 * leaves glue out, as glue is used implicitly.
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
            return JavaGlueDeclarations.isStepDefinition(method) || JavaGlueDeclarations.isParameterType(method)
                    || JavaGlueDeclarations.isArgumentConverter(method) || JavaGlueDeclarations.isHook(method);
        }
        return element instanceof PsiClass psiClass
                && (JavaGlueDeclarations.isMetaAnnotation(psiClass) || JavaGlueUsages.isMiddleware(psiClass));
    }

    @Override
    public @Nullable String getHint(@NotNull PsiElement element, @NotNull PsiFile file) {
        GlobalSearchScope scope = GlobalSearchScope.projectScope(element.getProject());
        if (element instanceof PsiMethod method && JavaGlueDeclarations.isHook(method)) {
            return wrappedHint(method, scope);
        }
        if (element instanceof PsiClass psiClass && !JavaGlueDeclarations.isMetaAnnotation(psiClass)) {
            int tags = 0;
            for (PsiClass tagType : JavaGlueUsages.tagTypesOfPolicy(psiClass)) {
                tags += count(tagType, scope);
            }
            return tags == 0 ? null : PickleFlowJavaBundle.message("code.vision.tags", tags);
        }
        int count = count(element, scope);
        if (count == 0) {
            return null;
        }
        if (element instanceof PsiMethod method) {
            if (JavaGlueDeclarations.isStepDefinition(method)) {
                return PickleFlowJavaBundle.message("code.vision.steps", count);
            }
            return JavaGlueDeclarations.isParameterType(method)
                    ? PickleFlowJavaBundle.message("code.vision.values", count)
                    : PickleFlowJavaBundle.message("code.vision.arguments", count);
        }
        return PickleFlowJavaBundle.message("code.vision.tags", count);
    }

    private static int count(PsiElement declaration, GlobalSearchScope scope) {
        int[] count = {0};
        JavaGlueUsages.process(declaration, scope, reference -> {
            count[0]++;
            return true;
        });
        return count[0];
    }

    /** @return what a hook wraps, by kind, such as {@code wraps 2 scenarios, 1 feature}; {@code null} for nothing */
    private static @Nullable String wrappedHint(PsiMethod hook, GlobalSearchScope scope) {
        return wrappedHint(hook, scope, node -> { });
    }

    /**
     * @param each passed each node the hook wraps
     * @return what a hook wraps, by kind, such as {@code wraps 2 scenarios, 1 feature}; {@code null} for nothing
     */
    static @Nullable String wrappedHint(PsiMethod hook, GlobalSearchScope scope, Consumer<GherkinWrapped> each) {
        Map<GherkinHook.Wraps, Integer> counts = new EnumMap<>(GherkinHook.Wraps.class);
        JavaGlueUsages.processWrapped(hook, scope, node -> {
            counts.merge(node.kind(), 1, Integer::sum);
            each.accept(node);
            return true;
        });
        if (counts.isEmpty()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        counts.forEach((kind, count) -> parts.add(switch (kind) {
            case FEATURE -> PickleFlowJavaBundle.message("code.vision.wrapped.features", count);
            case RULE -> PickleFlowJavaBundle.message("code.vision.wrapped.rules", count);
            case SCENARIO -> PickleFlowJavaBundle.message("code.vision.wrapped.scenarios", count);
        }));
        return PickleFlowJavaBundle.message("code.vision.wrapped", String.join(", ", parts));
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
