package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameIdentifierOwner;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.editor.intellij.gherkin.api.GherkinIcons;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Marks, in the gutter, a glue declaration with what of the feature files it leads to, navigating there. One provider
 * per kind of glue, so that each can be turned off under Settings | Editor | General | Gutter Icons. A declaration
 * nothing in a feature uses gets no mark.
 *
 * <p>It runs in the slow line-marker pass, and only for glue declarations; which feature uses what comes from
 * {@link GherkinFeatureUsages}, which keeps it per feature file.</p>
 */
public abstract class JavaGlueLineMarkerProvider extends RelatedItemLineMarkerProvider {

    /** What a mark leads to, and how it is told. */
    protected record Mark(@NotNull Set<PsiElement> targets, @NotNull @Nls String tooltip,
                          @NotNull @Nls String popupTitle) {}

    @Override
    public final @NotNull Icon getIcon() {
        return GherkinIcons.FEATURE;
    }

    /**
     * @param declaration a method or class, whose name the mark is at
     * @param scope       the feature files to look in
     * @return its mark, or {@code null} for a declaration of no kind this provider marks
     */
    protected abstract @Nullable Mark mark(@NotNull PsiNameIdentifierOwner declaration,
                                           @NotNull GlobalSearchScope scope);

    @Override
    protected final void collectNavigationMarkers(@NotNull PsiElement element,
                                                  @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        if (!(element instanceof PsiIdentifier identifier)
                || !(identifier.getParent() instanceof PsiNameIdentifierOwner declaration)
                || !(declaration instanceof PsiMethod || declaration instanceof PsiClass)
                || !identifier.equals(declaration.getNameIdentifier())) {
            return;
        }
        Mark mark = mark(declaration, GlobalSearchScope.projectScope(identifier.getProject()));
        if (mark != null && !mark.targets().isEmpty()) {
            result.add(NavigationGutterIconBuilder.create(getIcon())
                    .setTargets(mark.targets())
                    .setTooltipText(mark.tooltip())
                    .setPopupTitle(mark.popupTitle())
                    .createLineMarkerInfo(identifier));
        }
    }

    /** @return the feature elements referring to {@code declaration} */
    static Set<PsiElement> referring(PsiElement declaration, GlobalSearchScope scope) {
        Set<PsiElement> referring = new LinkedHashSet<>();
        JavaGlueUsages.process(declaration, scope, (PsiReference reference) -> {
            referring.add(reference.getElement());
            return true;
        });
        return referring;
    }

    /** Marks a step definition with the feature steps it matches. */
    public static final class Steps extends JavaGlueLineMarkerProvider {

        @Override
        public @NotNull String getName() {
            return PickleFlowJavaBundle.message("gutter.steps.name");
        }

        @Override
        protected @Nullable Mark mark(@NotNull PsiNameIdentifierOwner declaration, @NotNull GlobalSearchScope scope) {
            if (!(declaration instanceof PsiMethod method) || !JavaGlueDeclarations.isStepDefinition(method)) {
                return null;
            }
            Set<PsiElement> steps = referring(method, scope);
            return new Mark(steps, PickleFlowJavaBundle.message("code.vision.steps", steps.size()),
                    PickleFlowJavaBundle.message("gutter.steps.title", method.getName()));
        }
    }

    /** Marks a converter with the steps whose values, tables or DocStrings it converts. */
    public static final class Converters extends JavaGlueLineMarkerProvider {

        @Override
        public @NotNull String getName() {
            return PickleFlowJavaBundle.message("gutter.converters.name");
        }

        @Override
        protected @Nullable Mark mark(@NotNull PsiNameIdentifierOwner declaration, @NotNull GlobalSearchScope scope) {
            if (!(declaration instanceof PsiMethod method)) {
                return null;
            }
            boolean parameterType = JavaGlueDeclarations.isParameterType(method);
            if (!parameterType && !JavaGlueDeclarations.isArgumentConverter(method)) {
                return null;
            }
            Set<PsiElement> steps = referring(method, scope);
            return new Mark(steps, PickleFlowJavaBundle.message("gutter.converters.tooltip", steps.size()),
                    PickleFlowJavaBundle.message("gutter.converters.title", method.getName()));
        }
    }

    /** Marks a {@code @Meta} type with the tags naming it, and a policy with the tags of the types given it. */
    public static final class Tags extends JavaGlueLineMarkerProvider {

        @Override
        public @NotNull String getName() {
            return PickleFlowJavaBundle.message("gutter.tags.name");
        }

        @Override
        protected @Nullable Mark mark(@NotNull PsiNameIdentifierOwner declaration, @NotNull GlobalSearchScope scope) {
            if (!(declaration instanceof PsiClass psiClass)) {
                return null;
            }
            Set<PsiElement> tags = new LinkedHashSet<>();
            if (JavaGlueDeclarations.isMetaAnnotation(psiClass)) {
                tags.addAll(referring(psiClass, scope));
            } else {
                for (PsiClass tagType : JavaGlueUsages.tagTypesOfPolicy(psiClass)) {
                    tags.addAll(referring(tagType, scope));
                }
            }
            return new Mark(tags, PickleFlowJavaBundle.message("code.vision.tags", tags.size()),
                    PickleFlowJavaBundle.message("gutter.tags.title", String.valueOf(psiClass.getName())));
        }
    }

    /** Marks a hook with the features, rules and scenarios it wraps. */
    public static final class Hooks extends JavaGlueLineMarkerProvider {

        @Override
        public @NotNull String getName() {
            return PickleFlowJavaBundle.message("gutter.hooks.name");
        }

        @Override
        protected @Nullable Mark mark(@NotNull PsiNameIdentifierOwner declaration, @NotNull GlobalSearchScope scope) {
            if (!(declaration instanceof PsiMethod method) || !JavaGlueDeclarations.isHook(method)) {
                return null;
            }
            Set<PsiElement> wrapped = new LinkedHashSet<>();
            String tooltip = JavaGlueCodeVisionProvider.wrappedHint(method, scope, node -> wrapped.add(node.node()));
            return new Mark(wrapped, tooltip != null ? tooltip : "",
                    PickleFlowJavaBundle.message("gutter.hooks.title", method.getName()));
        }
    }
}
