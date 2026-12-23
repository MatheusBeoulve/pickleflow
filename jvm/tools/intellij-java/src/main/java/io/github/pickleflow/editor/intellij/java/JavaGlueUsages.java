package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.Processor;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinUse;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinWrapped;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the feature files' references to glue, looking only in the files that hold a word every referring feature
 * holds: a literal word of a step definition's pattern, a tag type's name, an enum constant's name. A parameter type
 * or a converter is referred to by values and arguments, which hold no such word, so every feature file is looked in.
 * What the glue is (a method's patterns, a tag type's names, a tag's policy) is the shared glue rules' reading of the
 * module declaring it ({@link PsiModuleGlue}).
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
    static boolean process(PsiElement target, GlobalSearchScope scope,
                           Processor<? super PsiReference> processor) {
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
    static boolean processUses(PsiElement target, GlobalSearchScope scope,
                               Processor<? super GherkinUse> processor) {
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
    static boolean processWrapped(PsiMethod hook, GlobalSearchScope scope,
                                  Processor<? super GherkinWrapped> processor) {
        return hook.getProject().getService(GherkinFeatureUsages.class).processWrapped(hook, scope, processor);
    }

    /**
     * Passes each feature, rule and scenario of the project's feature files that {@code configurer} configures to
     * {@code processor}.
     *
     * @return {@code false} if {@code processor} stopped, {@code true} otherwise
     */
    static boolean processConfigured(PsiClass configurer, GlobalSearchScope scope,
                                     Processor<? super GherkinWrapped> processor) {
        return configurer.getProject().getService(GherkinFeatureUsages.class)
                .processConfigured(configurer, scope, processor);
    }

    /** {@code io.github.pickleflow.platform.api.Middleware}, what a policy is, named as the plugin does not depend on it. */
    private static final String MIDDLEWARE = "io.github.pickleflow.platform.api.Middleware";

    /** @return whether {@code psiClass} is a middleware, which a {@code @PolicyBy} may name as a tag's policy */
    static boolean isMiddleware(PsiClass psiClass) {
        return InheritanceUtil.isInheritor(psiClass, MIDDLEWARE);
    }

    /**
     * @param policy a class
     * @return the {@code @Meta} tag types whose policy it is, as the glue rules read each tag type: the classes a
     *         {@code @PolicyBy} naming it is written on are only where to look
     */
    static List<PsiClass> tagTypesOfPolicy(PsiClass policy) {
        if (!isMiddleware(policy)) {
            return List.of();
        }
        Set<PsiClass> tagTypes = new LinkedHashSet<>();
        for (PsiReference reference : ReferencesSearch.search(policy,
                GlobalSearchScope.projectScope(policy.getProject())).findAll()) {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(reference.getElement(), PsiAnnotation.class);
            PsiClass candidate = annotation != null
                    && JavaTagImplementationSearch.POLICY_BY.equals(annotation.getQualifiedName())
                    ? PsiTreeUtil.getParentOfType(annotation, PsiClass.class)
                    : null;
            TagDeclaration<PsiClass> tag = candidate == null ? null : moduleGlue(candidate).tag(candidate);
            if (tag != null && tag.policy() != null && tag.policy().middleware().isEquivalentTo(policy)) {
                tagTypes.add(candidate);
            }
        }
        return List.copyOf(tagTypes);
    }

    /** @return words one of which every feature referring to {@code target} holds; none when not known */
    static Collection<String> words(PsiElement target) {
        if (target instanceof PsiEnumConstant constant) {
            return List.of(constant.getName());
        }
        if (target instanceof PsiClass psiClass && psiClass.isAnnotationType()) {
            return tagNames(psiClass);
        }
        if (target instanceof PsiMethod method) {
            PsiClass owner = method.getContainingClass();
            if (owner != null && owner.isAnnotationType()) {
                return tagNames(owner);
            }
            return patternWords(method);
        }
        return List.of();
    }

    /**
     * One word of each pattern the method binds, as the glue rules read its step definitions, those refused for their
     * converters included, as features still refer to them; none when a pattern has none, as it may match without
     * one, or when the method is no step definition the rules read.
     */
    private static Collection<String> patternWords(PsiMethod method) {
        Set<String> words = new LinkedHashSet<>();
        for (GlueStep<PsiClass, PsiMethod> step : moduleGlue(method).steps(method)) {
            String word = step.stepType().patternKind() == StepType.PatternKind.REGEX
                    ? null
                    : literalWord(step.stepType().pattern());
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
    static @Nullable String literalWord(String expression) {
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

    /**
     * The names a tag type is written by, its name and its aliases, as the glue rules read it, composed {@code @Meta}
     * included; none when it is no tag type the rules read.
     */
    private static Collection<String> tagNames(PsiClass tagType) {
        TagDeclaration<PsiClass> tag = moduleGlue(tagType).tag(tagType);
        return tag == null ? List.of() : tag.type().names();
    }

    private static PsiModuleGlue moduleGlue(PsiElement element) {
        return JavaPsiGlueContributor.moduleGlue(element.getProject(),
                ModuleUtilCore.findModuleForPsiElement(element));
    }
}
