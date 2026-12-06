package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.ClassUtil;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Scans live IntelliJ Java PSI (uncompiled sources + library dependencies) for {@code @Step}, {@code @Given},
 * {@code @When}, {@code @Then}, composed step annotations, {@code @ParameterType}, {@code @DataTableType}, and
 * {@code @DocStringType}.
 */
final class JavaPsiStepReader {

    static final String STEP = "io.pickleflow.glue.annotation.api.Step";
    static final String STEP_LIST = "io.pickleflow.glue.annotation.api.Step.List";
    static final String PARAMETER_TYPE = "io.pickleflow.glue.annotation.api.ParameterType";
    static final String DATA_TABLE_TYPE = "io.pickleflow.glue.annotation.api.DataTableType";
    static final String DOC_STRING_TYPE = "io.pickleflow.glue.annotation.api.DocStringType";
    static final String DATA_TABLE = "io.pickleflow.gherkin.model.DataTable";
    static final String DOC_STRING = "io.pickleflow.gherkin.model.DocString";

    private static final Set<String> IGNORED_RETURN_TYPES = Set.of(
            "java.lang.String", "java.lang.Object", "java.lang.Void", "void");

    record Result(
            @NotNull List<StepType> stepTypes,
            @NotNull Collection<ParameterTypeSchema> parameterTypes,
            @NotNull List<String> docStringTypes,
            @NotNull Map<String, PsiMethod> targets) {}

    private JavaPsiStepReader() {}

    static @NotNull Result scan(@NotNull Project project, @NotNull GlobalSearchScope scope) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();

        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema def : ParameterTypeSchema.defaults()) {
            parameterTypes.put(def.placeholder(), def);
        }
        Set<String> claimedPlaceholders = new HashSet<>();
        Set<String> dataTableReturnTypes = new HashSet<>();
        Set<String> docStringReturnTypes = new HashSet<>();
        Set<String> docStringKeys = new HashSet<>();
        List<String> docStringTypes = new ArrayList<>();

        readParameterTypes(facade, scope, eval, parameterTypes, claimedPlaceholders);
        readConverterTypes(facade, scope, DATA_TABLE_TYPE, eval, docStringKeys, docStringTypes, dataTableReturnTypes, false);
        readConverterTypes(facade, scope, DOC_STRING_TYPE, eval, docStringKeys, docStringTypes, docStringReturnTypes, true);

        PsiClass stepAnnClass = facade.findClass(STEP, scope);
        if (stepAnnClass == null) {
            return new Result(List.of(), List.copyOf(parameterTypes.values()), List.copyOf(docStringTypes), Map.of());
        }

        // Discover @Step plus @Given, @When, @Then, @Step.List, and user annotations meta-annotated with @Step.
        Set<PsiClass> stepCarriers = discoverStepCarriers(stepAnnClass, scope);
        PsiClass stepListClass = facade.findClass(STEP_LIST, scope);

        Set<PsiMethod> candidateMethods = new HashSet<>();
        for (PsiClass carrier : stepCarriers) {
            candidateMethods.addAll(AnnotatedElementsSearch.searchPsiMethods(carrier, scope).findAll());
        }
        if (stepListClass != null) {
            candidateMethods.addAll(AnnotatedElementsSearch.searchPsiMethods(stepListClass, scope).findAll());
        }

        List<PsiMethod> sortedMethods = new ArrayList<>(candidateMethods);
        sortedMethods.sort(Comparator.comparing(m -> methodKey(m)));

        List<StepType> stepTypes = new ArrayList<>();
        Map<String, PsiMethod> targets = new LinkedHashMap<>();
        Set<String> seenIds = new HashSet<>();

        for (PsiMethod method : sortedMethods) {
            if (method.hasModifierProperty(PsiModifier.ABSTRACT) && method.getContainingClass() != null
                    && method.getContainingClass().isAnnotationType()) {
                continue;
            }
            List<Map<String, Object>> bindings = stepBindings(method, stepCarriers, eval);
            if (bindings.isEmpty()) {
                continue;
            }
            boolean methodDeprecated = method.hasAnnotation(JavaPsiAnnotationHelper.DEPRECATED);
            ArgumentSignature signature = extractSignature(method, dataTableReturnTypes, docStringReturnTypes);
            String ownerName = classNameOf(method.getContainingClass());

            for (Map<String, Object> binding : bindings) {
                String pattern = JavaPsiAnnotationHelper.stringOrEmpty(binding.get("value")).strip();
                if (pattern.isEmpty()) {
                    continue;
                }
                StepType.Kind kind = parseKind(binding.get("kind"));
                StepType.PatternKind patternKind = parsePatternKind(binding.get("patternKind"));
                String description = JavaPsiAnnotationHelper.stringOrEmpty(binding.get("description"));
                String deprecated = JavaPsiAnnotationHelper.stringOrEmpty(binding.get("deprecated"));
                if (deprecated.isEmpty() && methodDeprecated) {
                    deprecated = "Deprecated";
                }
                String id = uniqueStepId(ownerName, method.getName(), seenIds);
                try {
                    stepTypes.add(new StepType(
                            id, kind, pattern, patternKind, signature.parameters(), signature.argument(),
                            description, deprecated));
                    targets.put(id, method);
                } catch (IllegalArgumentException ignored) {
                    // ignore incomplete/invalid step regex or expression while user edits Java source
                }
            }
        }

        return new Result(
                List.copyOf(stepTypes),
                List.copyOf(parameterTypes.values()),
                List.copyOf(docStringTypes),
                Map.copyOf(targets));
    }

    private static Set<PsiClass> discoverStepCarriers(PsiClass stepClass, GlobalSearchScope scope) {
        Set<PsiClass> carriers = new LinkedHashSet<>();
        carriers.add(stepClass);
        Deque<PsiClass> queue = new ArrayDeque<>();
        queue.add(stepClass);
        int depth = 0;
        while (!queue.isEmpty() && depth < 3) {
            int size = queue.size();
            for (int i = 0; i < size; i++) {
                PsiClass current = queue.poll();
                for (PsiClass found : AnnotatedElementsSearch.searchPsiClasses(current, scope).findAll()) {
                    if (found.isAnnotationType() && carriers.add(found)) {
                        queue.add(found);
                    }
                }
            }
            depth++;
        }
        return carriers;
    }

    private static List<Map<String, Object>> stepBindings(PsiMethod method,
                                                          Set<PsiClass> carriers,
                                                          PsiConstantEvaluationHelper eval) {
        List<Map<String, Object>> bindings = new ArrayList<>();
        for (PsiAnnotation ann : method.getAnnotations()) {
            String qName = ann.getQualifiedName();
            if (STEP_LIST.equals(qName)) {
                Object value = JavaPsiAnnotationHelper.evaluate(ann.findAttributeValue("value"), eval);
                if (value instanceof List<?> nestedList) {
                    for (Object item : nestedList) {
                        if (item instanceof PsiAnnotation stepAnn) {
                            bindings.add(JavaPsiAnnotationHelper.readAnnotationAttributes(stepAnn, eval));
                        }
                    }
                } else if (value instanceof PsiAnnotation single) {
                    bindings.add(JavaPsiAnnotationHelper.readAnnotationAttributes(single, eval));
                }
                continue;
            }
            PsiClass annClass = ann.resolveAnnotationType();
            if (annClass == null || !carriers.contains(annClass)) {
                continue;
            }
            if (STEP.equals(qName)) {
                bindings.add(JavaPsiAnnotationHelper.readAnnotationAttributes(ann, eval));
                continue;
            }
            Map<String, Object> resolved = resolveMetaStepDefaults(annClass, carriers, eval, new HashSet<>());
            if (resolved != null) {
                Map<String, Object> merged = new LinkedHashMap<>(resolved);
                JavaPsiAnnotationHelper.applyAliasForOverrides(ann, STEP, merged, eval);
                bindings.add(merged);
            }
        }
        return bindings;
    }

    private static @Nullable Map<String, Object> resolveMetaStepDefaults(PsiClass annClass,
                                                                         Set<PsiClass> carriers,
                                                                         PsiConstantEvaluationHelper eval,
                                                                         Set<PsiClass> visited) {
        if (!visited.add(annClass)) {
            return null;
        }
        PsiAnnotation directStep = annClass.getAnnotation(STEP);
        if (directStep != null) {
            return JavaPsiAnnotationHelper.readAnnotationAttributes(directStep, eval);
        }
        for (PsiAnnotation meta : annClass.getAnnotations()) {
            PsiClass metaClass = meta.resolveAnnotationType();
            if (metaClass == null || !carriers.contains(metaClass)) {
                continue;
            }
            Map<String, Object> inherited = resolveMetaStepDefaults(metaClass, carriers, eval, visited);
            if (inherited != null) {
                Map<String, Object> merged = new LinkedHashMap<>(inherited);
                JavaPsiAnnotationHelper.applyAliasForOverrides(meta, STEP, merged, eval);
                return merged;
            }
        }
        return null;
    }

    private static void readParameterTypes(JavaPsiFacade facade,
                                           GlobalSearchScope scope,
                                           PsiConstantEvaluationHelper eval,
                                           Map<String, ParameterTypeSchema> parameterTypes,
                                           Set<String> claimedPlaceholders) {
        PsiClass paramAnn = facade.findClass(PARAMETER_TYPE, scope);
        if (paramAnn == null) {
            return;
        }
        List<PsiMethod> methods = new ArrayList<>(AnnotatedElementsSearch.searchPsiMethods(paramAnn, scope).findAll());
        methods.sort(Comparator.comparing(JavaPsiStepReader::methodKey));
        for (PsiMethod method : methods) {
            PsiAnnotation ann = method.getAnnotation(PARAMETER_TYPE);
            if (ann == null) {
                continue;
            }
            Map<String, Object> values = JavaPsiAnnotationHelper.readAnnotationAttributes(ann, eval);
            String placeholder = JavaPsiAnnotationHelper.stringOrEmpty(values.get("value"));
            List<String> regexps = JavaPsiAnnotationHelper.asStringList(values.get("regexps"));
            int valueGroup = JavaPsiAnnotationHelper.asInt(values.get("valueGroup"), 0);
            String escape = JavaPsiAnnotationHelper.stringOrEmpty(values.get("escape"));
            String description = JavaPsiAnnotationHelper.stringOrEmpty(values.get("description"));
            PsiType returnType = method.getReturnType();
            String typeName = returnType != null ? returnType.getPresentableText() : ParameterTypeSchema.ANY;
            if (!placeholder.isEmpty() && !regexps.isEmpty() && claimedPlaceholders.add(placeholder)) {
                try {
                    parameterTypes.put(placeholder,
                            new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, typeName, description));
                } catch (IllegalArgumentException ignored) {
                    // ignore incomplete placeholder/regexp while editing Java source
                }
            }
        }
    }

    private static void readConverterTypes(JavaPsiFacade facade,
                                           GlobalSearchScope scope,
                                           String annFqn,
                                           PsiConstantEvaluationHelper eval,
                                           Set<String> docStringKeys,
                                           List<String> docStringTypes,
                                           Set<String> returnTypes,
                                           boolean collectContentTypes) {
        PsiClass annClass = facade.findClass(annFqn, scope);
        if (annClass == null) {
            return;
        }
        List<PsiMethod> methods = new ArrayList<>(AnnotatedElementsSearch.searchPsiMethods(annClass, scope).findAll());
        methods.sort(Comparator.comparing(JavaPsiStepReader::methodKey));
        for (PsiMethod method : methods) {
            if (collectContentTypes) {
                PsiAnnotation ann = method.getAnnotation(annFqn);
                if (ann != null) {
                    Object raw = JavaPsiAnnotationHelper.evaluate(ann.findAttributeValue("value"), eval);
                    for (String ct : JavaPsiAnnotationHelper.asStringList(raw)) {
                        String stripped = ct.strip();
                        if (!stripped.isEmpty() && docStringKeys.add(stripped.toLowerCase(Locale.ROOT))) {
                            docStringTypes.add(stripped);
                        }
                    }
                }
            }
            PsiType result = method.getReturnType();
            if (result != null) {
                String canonical = normalizedCanonicalType(result);
                if (!canonical.isEmpty() && !IGNORED_RETURN_TYPES.contains(canonical)) {
                    returnTypes.add(canonical);
                }
            }
        }
    }

    private record ArgumentSignature(List<StepType.Parameter> parameters, StepType.Argument argument) {}

    private static ArgumentSignature extractSignature(PsiMethod method,
                                                      Set<String> dataTableReturnTypes,
                                                      Set<String> docStringReturnTypes) {
        PsiParameter[] params = method.getParameterList().getParameters();
        if (params.length == 0) {
            return new ArgumentSignature(List.of(), StepType.Argument.NONE);
        }
        StepType.Argument argument = StepType.Argument.NONE;
        int captureCount = params.length;
        String lastCanonical = normalizedCanonicalType(params[params.length - 1].getType());
        if (DATA_TABLE.equals(lastCanonical) || dataTableReturnTypes.contains(lastCanonical)) {
            argument = StepType.Argument.DATA_TABLE;
            captureCount--;
        } else if (DOC_STRING.equals(lastCanonical) || docStringReturnTypes.contains(lastCanonical)) {
            argument = StepType.Argument.DOC_STRING;
            captureCount--;
        }
        List<StepType.Parameter> list = new ArrayList<>(captureCount);
        for (int i = 0; i < captureCount; i++) {
            String name = params[i].getName();
            String type = params[i].getType().getPresentableText();
            list.add(StepType.Parameter.of(name, type));
        }
        return new ArgumentSignature(List.copyOf(list), argument);
    }

    private static String normalizedCanonicalType(PsiType type) {
        return type.getCanonicalText();
    }

    private static StepType.Kind parseKind(@Nullable Object value) {
        if (value instanceof String s) {
            try {
                return StepType.Kind.valueOf(s);
            } catch (IllegalArgumentException ignored) {
                // fallback below
            }
        }
        return StepType.Kind.ANY;
    }

    private static StepType.PatternKind parsePatternKind(@Nullable Object value) {
        if (value instanceof String s) {
            try {
                return StepType.PatternKind.valueOf(s);
            } catch (IllegalArgumentException ignored) {
                // fallback below
            }
        }
        return StepType.PatternKind.EXPRESSION;
    }

    private static String uniqueStepId(String ownerName, String methodName, Set<String> seen) {
        String base = ownerName + "#" + methodName;
        if (seen.add(base)) {
            return base;
        }
        int suffix = 2;
        while (!seen.add(base + "#" + suffix)) {
            suffix++;
        }
        return base + "#" + suffix;
    }

    private static String methodKey(PsiMethod method) {
        return classNameOf(method.getContainingClass()) + "#" + method.getName()
                + "#" + method.getParameterList().getParametersCount();
    }

    private static String classNameOf(@Nullable PsiClass psiClass) {
        if (psiClass == null) {
            return "";
        }
        String jvm = ClassUtil.getJVMClassName(psiClass);
        if (jvm != null) {
            return jvm;
        }
        String qname = psiClass.getQualifiedName();
        return qname != null ? qname : (psiClass.getName() != null ? psiClass.getName() : "");
    }
}
