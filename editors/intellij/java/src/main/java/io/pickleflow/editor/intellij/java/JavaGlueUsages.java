package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.Processor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUse;
import io.pickleflow.editor.intellij.gherkin.api.GherkinWrapped;
import io.pickleflow.gherkin.model.step.StepType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the feature files' references to glue, looking only in the files that hold a word every referring feature
 * holds: a literal word of a step definition's pattern, a tag type's name, an enum constant's name. A parameter type
 * or a converter is referred to by values and arguments, which hold no such word, so every feature file is looked in.
 */
final class JavaGlueUsages {

    /** Placeholders, as {@code {sku}} or {@code $sku}, which a step's text holds a value in place of. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[^{}]*}|\\$[\\p{L}_][\\p{L}\\p{N}_.]*");

    /** The shortest word worth looking for: shorter ones, such as {@code a}, are in most files. */
    private static final int SHORTEST_WORD = 3;

    private JavaGlueUsages() {}

    /**
     * Passes each reference of the project's feature files to {@code target} to {@code processor}.
     *
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    static boolean process(@NotNull PsiElement target, @NotNull GlobalSearchScope scope,
                           @NotNull Processor<? super PsiReference> processor) {
        Collection<String> words = ReadAction.compute(() -> target.isValid() ? words(target) : List.of());
        return target.getProject().getService(GherkinFeatureUsages.class)
                .processReferences(target, scope, words, processor);
    }

    /**
     * Passes each element of the project's feature files that refers to {@code target} to {@code processor}, once
     * however many of its parts do, with which part of a feature it is.
     *
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    static boolean processUses(@NotNull PsiElement target, @NotNull GlobalSearchScope scope,
                               @NotNull Processor<? super GherkinUse> processor) {
        Collection<String> words = ReadAction.compute(() -> target.isValid() ? words(target) : List.of());
        return target.getProject().getService(GherkinFeatureUsages.class)
                .processUses(target, scope, words, processor);
    }

    /**
     * Passes each feature, rule and scenario of the project's feature files that {@code hook} wraps to
     * {@code processor}.
     *
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    static boolean processWrapped(@NotNull PsiMethod hook, @NotNull GlobalSearchScope scope,
                                  @NotNull Processor<? super GherkinWrapped> processor) {
        return hook.getProject().getService(GherkinFeatureUsages.class).processWrapped(hook, scope, processor);
    }

    /**
     * Passes each feature, rule and scenario of the project's feature files that {@code configurer} configures to
     * {@code processor}.
     *
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    static boolean processConfigured(@NotNull PsiClass configurer, @NotNull GlobalSearchScope scope,
                                     @NotNull Processor<? super GherkinWrapped> processor) {
        return configurer.getProject().getService(GherkinFeatureUsages.class)
                .processConfigured(configurer, scope, processor);
    }

    /** {@code io.pickleflow.platform.api.Middleware}, what a policy is, named as the plugin does not depend on it. */
    private static final String MIDDLEWARE = "io.pickleflow.platform.api.Middleware";

    /** @return whether {@code psiClass} is a middleware, which a {@code @PolicyBy} may name as a tag's policy */
    static boolean isMiddleware(@NotNull PsiClass psiClass) {
        return InheritanceUtil.isInheritor(psiClass, MIDDLEWARE);
    }

    /**
     * @param policy a class
     * @return the {@code @Meta} tag types whose {@code @PolicyBy} names it: none when it is no middleware
     */
    static @NotNull List<PsiClass> tagTypesOfPolicy(@NotNull PsiClass policy) {
        if (!isMiddleware(policy)) {
            return List.of();
        }
        Set<PsiClass> tagTypes = new LinkedHashSet<>();
        for (PsiReference reference : ReferencesSearch.search(policy,
                GlobalSearchScope.projectScope(policy.getProject())).findAll()) {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(reference.getElement(), PsiAnnotation.class);
            PsiClass tagType = annotation != null && JavaTagImplementationSearch.POLICY_BY.equals(annotation.getQualifiedName())
                    ? PsiTreeUtil.getParentOfType(annotation, PsiClass.class)
                    : null;
            if (tagType != null && JavaGlueDeclarations.isMetaAnnotation(tagType)) {
                tagTypes.add(tagType);
            }
        }
        return List.copyOf(tagTypes);
    }

    /** @return words one of which every feature referring to {@code target} holds; none when not known */
    static @NotNull Collection<String> words(@NotNull PsiElement target) {
        if (target instanceof PsiEnumConstant constant) {
            return List.of(constant.getName());
        }
        if (target instanceof PsiClass psiClass && JavaGlueDeclarations.isMetaAnnotation(psiClass)) {
            return tagNames(psiClass);
        }
        if (target instanceof PsiMethod method) {
            if (JavaGlueDeclarations.isMetaAttribute(method) && method.getContainingClass() != null) {
                return tagNames(method.getContainingClass());
            }
            if (JavaGlueDeclarations.isStepDefinition(method)) {
                return patternWords(method);
            }
        }
        return List.of();
    }

    /** One word of each pattern the method binds; none when a pattern has none, as it may match without one. */
    private static Collection<String> patternWords(PsiMethod method) {
        PsiConstantEvaluationHelper eval = JavaPsiFacade.getInstance(method.getProject()).getConstantEvaluationHelper();
        Set<String> words = new LinkedHashSet<>();
        for (Map<String, Object> binding : JavaPsiStepReader.stepBindings(method, new JavaPsiAnnotationModel(eval))) {
            String pattern = JavaPsiAnnotationHelper.stringOrEmpty(binding.get("value"));
            String word = JavaPsiStepReader.parsePatternKind(binding.get("patternKind")) == StepType.PatternKind.REGEX
                    ? null
                    : literalWord(pattern);
            if (word == null) {
                return List.of();
            }
            words.add(word);
        }
        return words;
    }

    /**
     * @param expression a step expression
     * @return its longest word that its steps hold as it is written: neither in a placeholder nor touching one, so no
     *         value runs into it; {@code null} when it has none. Words are split as the word index splits a feature,
     *         which has no words scanner of its own: from a Java identifier start through Java identifier parts, so a
     *         word such as {@code concluída} is whole
     */
    static @Nullable String literalWord(@NotNull String expression) {
        boolean[] placeholder = new boolean[expression.length()];
        Matcher matcher = PLACEHOLDER.matcher(expression);
        while (matcher.find()) {
            for (int i = matcher.start(); i < matcher.end(); i++) {
                placeholder[i] = true;
            }
        }
        String longest = null;
        int i = 0;
        while (i < expression.length()) {
            if (!Character.isJavaIdentifierStart(expression.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            boolean literal = true;
            while (i < expression.length() && Character.isJavaIdentifierPart(expression.charAt(i))) {
                literal &= !placeholder[i];
                i++;
            }
            boolean touching = (start > 0 && placeholder[start - 1]) || (i < expression.length() && placeholder[i]);
            if (literal && !touching && i - start >= SHORTEST_WORD
                    && (longest == null || i - start > longest.length())) {
                longest = expression.substring(start, i);
            }
        }
        return longest;
    }

    /** The names a tag type is written by: its own, an explicit one, and its aliases; none when not readable. */
    private static Collection<String> tagNames(PsiClass tagType) {
        PsiAnnotation meta = tagType.getAnnotation(JavaPsiMetaTagReader.META);
        if (meta == null || tagType.getName() == null) {
            // composed with @Meta through another annotation, whose names are not read here
            return List.of();
        }
        PsiConstantEvaluationHelper eval = JavaPsiFacade.getInstance(tagType.getProject()).getConstantEvaluationHelper();
        Set<String> names = new LinkedHashSet<>();
        names.add(tagType.getName());
        String explicit = JavaPsiAnnotationHelper.stringOrEmpty(
                JavaPsiAnnotationHelper.evaluate(meta.findAttributeValue("value"), eval));
        if (!explicit.isBlank()) {
            names.add(explicit.strip());
        }
        for (String alias : JavaPsiAnnotationHelper.asStringList(
                JavaPsiAnnotationHelper.evaluate(meta.findAttributeValue("aliases"), eval))) {
            if (!alias.isBlank()) {
                names.add(alias.strip());
            }
        }
        return names;
    }
}
