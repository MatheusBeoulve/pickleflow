package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.glue.annotation.api.Around;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the hooks of Java glue: the {@code @Around} methods, composed annotations and repeated ones included, as the
 * processor reads them. A hook of a scope no feature node opens, such as the run's, wraps no node and is left out.
 */
final class JavaPsiHookReader {

    private static final String AROUND = Around.class.getName();
    private static final String AROUND_LIST = Around.List.class.getCanonicalName();

    /**
     * The hooks reaching a feature.
     *
     * @param targets their methods, by {@link GherkinHook#id()}
     */
    record Result(@NotNull List<GherkinHook> hooks, @NotNull Map<String, PsiMethod> targets) {}

    /** A hook as a build module's glue reads it, whichever feature it is for. */
    record ModuleHook(@NotNull GherkinHook hook, @NotNull PsiMethod method, @NotNull JavaGlueReach reach) {}

    private JavaPsiHookReader() {}

    /**
     * @param scope a hook's scope, as {@code @Around} names it
     * @return the kind of feature node whose runs the runtime opens that scope for, or {@code null} for a scope no
     *         node opens, such as the run's, or one the runtime does not have
     */
    static @Nullable GherkinHook.Wraps wraps(@NotNull String scope) {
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
    static boolean wrapsFeatureNodes(@NotNull PsiMethod method) {
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(
                JavaPsiFacade.getInstance(method.getProject()).getConstantEvaluationHelper());
        List<Map<String, Object>> bindings = new ArrayList<>();
        for (PsiAnnotation annotation : method.getAnnotations()) {
            ComposedAnnotations.collectBindings(model, annotation, AROUND, bindings);
        }
        return !bindings.isEmpty() && bindings.stream()
                .allMatch(binding -> wraps(JavaPsiAnnotationHelper.stringOrEmpty(binding.get("scope"))) != null);
    }

    /**
     * @return the hooks of {@code hooks} that reach a feature of {@code targetModule} in {@code featurePackage}
     */
    static @NotNull Result forFeature(@NotNull List<ModuleHook> hooks,
                                      @Nullable Module targetModule,
                                      @Nullable String featurePackage) {
        List<GherkinHook> reaching = new ArrayList<>();
        Map<String, PsiMethod> targets = new HashMap<>();
        for (ModuleHook hook : hooks) {
            if (hook.reach().whyNotReaching(targetModule, featurePackage) == null) {
                reaching.add(hook.hook());
                targets.put(hook.hook().id(), hook.method());
            }
        }
        return new Result(List.copyOf(reaching), Map.copyOf(targets));
    }

    /**
     * Reads the hooks {@code scope} holds, whichever feature they reach: one for each scope a method wraps, selecting
     * what its {@code @Where} filters and {@code @Meta} tag annotations select, its class's and package's with its own;
     * listed as a run reads them, by {@link JavaGlueMethods#RUN_ORDER}.
     */
    static @NotNull List<ModuleHook> readModule(@NotNull Project project,
                                                @NotNull GlobalSearchScope scope,
                                                @NotNull List<TagType> tagTypes) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiClass around = facade.findClass(AROUND, scope);
        if (around == null) {
            return List.of();
        }
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(eval);
        Map<String, TagType> tagTypesById = new HashMap<>(tagTypes.size());
        for (TagType tagType : tagTypes) {
            tagTypesById.put(tagType.id(), tagType);
        }

        Set<PsiMethod> candidates = new HashSet<>();
        for (PsiClass carrier : JavaGlueMethods.discoverCarriers(around, scope)) {
            candidates.addAll(AnnotatedElementsSearch.searchPsiMethods(carrier, scope).findAll());
        }
        PsiClass aroundList = facade.findClass(AROUND_LIST, scope);
        if (aroundList != null) {
            candidates.addAll(AnnotatedElementsSearch.searchPsiMethods(aroundList, scope).findAll());
        }
        List<PsiMethod> methods = new ArrayList<>(candidates);
        // as a run reads them: equal orders wrap in this order
        methods.sort(JavaGlueMethods.RUN_ORDER);

        List<ModuleHook> hooks = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (PsiMethod method : methods) {
            PsiClass owner = method.getContainingClass();
            if (owner == null || owner.isAnnotationType()) {
                continue;
            }
            JavaGlueReach reach = JavaGlueReach.of(owner, facade, eval);
            List<Map<String, Object>> bindings = new ArrayList<>();
            for (PsiAnnotation annotation : method.getAnnotations()) {
                ComposedAnnotations.collectBindings(model, annotation, AROUND, bindings);
            }
            if (bindings.isEmpty()) {
                continue;
            }
            String where = JavaGlueMethods.whereOf(method, owner, facade, model, eval, tagTypesById);
            for (Map<String, Object> binding : bindings) {
                GherkinHook.Wraps wraps = wraps(JavaPsiAnnotationHelper.stringOrEmpty(binding.get("scope")));
                if (wraps == null) {
                    continue;
                }
                int order = binding.get("order") instanceof Number number ? number.intValue() : 0;
                String id = JavaGlueMethods.uniqueId(JavaPsiAnnotationModel.classId(owner), method.getName(),
                        seenIds);
                hooks.add(new ModuleHook(new GherkinHook(id, wraps, order, where, JavaGlueMethods.label(method)),
                        method, reach));
            }
        }
        return List.copyOf(hooks);
    }
}
