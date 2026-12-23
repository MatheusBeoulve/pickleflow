package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiMethod;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.github.pickleflow.glue.annotation.api.Around;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The feature nodes a hook's {@code @Around} scope wraps: a hook of a scope no feature node opens, such as the run's,
 * wraps no node. What hooks reach a feature is the shared glue rules' reading ({@link PsiModuleGlue}).
 */
final class JavaPsiHookReader {

    private static final String AROUND = Around.class.getName();

    private JavaPsiHookReader() {}

    /**
     * @param scope a hook's scope, as {@code @Around} names it
     * @return the kind of feature node whose runs the runtime opens that scope for, or {@code null} for a scope no
     *         node opens, such as the run's, or one the runtime does not have
     */
    static GherkinHook.@Nullable Wraps wraps(String scope) {
        // the runtime's scopes (its TreeBuilder): a feature, a rule, and a scenario or an outline's row each open one
        return switch (scope.strip()) {
            case "feature" -> GherkinHook.Wraps.FEATURE;
            case "rule" -> GherkinHook.Wraps.RULE;
            case "scenario" -> GherkinHook.Wraps.SCENARIO;
            default -> null;
        };
    }

    /**
     * @param method a method
     * @return whether it is a hook, every scope of which a feature node opens: one that wraps nodes of features, so
     *         that wrapping none of them means it never runs
     */
    static boolean wrapsFeatureNodes(PsiMethod method) {
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(
                JavaPsiFacade.getInstance(method.getProject()).getConstantEvaluationHelper());
        List<Map<String, Object>> bindings = new ArrayList<>();
        for (PsiAnnotation annotation : method.getAnnotations()) {
            ComposedAnnotations.collectBindings(model, annotation, AROUND, bindings);
        }
        return !bindings.isEmpty() && bindings.stream()
                .allMatch(binding -> wraps(UastAnnotationReader.stringOrEmpty(binding.get("scope"))) != null);
    }
}
