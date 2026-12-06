package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.ClassUtil;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DefaultConverter;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Transpose;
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

    static final String GLUE = Glue.class.getName();
    static final String STEP = Step.class.getName();
    static final String STEP_LIST = Step.List.class.getCanonicalName();
    static final String PARAMETER_TYPE = ParameterType.class.getName();
    static final String DATA_TABLE_TYPE = DataTableType.class.getName();
    static final String DOC_STRING_TYPE = DocStringType.class.getName();
    static final String DEFAULT_CONVERTER = DefaultConverter.class.getName();
    static final String TRANSPOSE = Transpose.class.getName();
    static final String DATA_TABLE = DataTable.class.getName();
    static final String DOC_STRING = DocString.class.getName();

    private static final Set<String> IGNORED_RETURN_TYPES = Set.of(
            String.class.getName(), Object.class.getName(), Void.class.getName(), "void");

    record Result(
            @NotNull List<StepType> stepTypes,
            @NotNull Collection<ParameterTypeSchema> parameterTypes,
            @NotNull List<String> docStringTypes,
            @NotNull Map<String, PsiMethod> targets) {}

    private JavaPsiStepReader() {}

    static @NotNull Result scan(@NotNull Project project, @NotNull GlobalSearchScope scope) {
        return scan(project, scope, null, null);
    }

    static @NotNull Result scan(@NotNull Project project,
                                @NotNull GlobalSearchScope scope,
                                @Nullable Module targetModule) {
        return scan(project, scope, targetModule, null);
    }

    static @NotNull Result scan(@NotNull Project project,
                                @NotNull GlobalSearchScope scope,
                                @Nullable Module targetModule,
                                @Nullable String featurePackage) {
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

        readParameterTypes(facade, scope, targetModule, featurePackage, eval, parameterTypes, claimedPlaceholders);
        readConverterTypes(facade, scope, targetModule, featurePackage, DATA_TABLE_TYPE, eval, docStringKeys,
                docStringTypes, dataTableReturnTypes, false);
        readConverterTypes(facade, scope, targetModule, featurePackage, DOC_STRING_TYPE, eval, docStringKeys,
                docStringTypes, docStringReturnTypes, true);
        boolean hasDefaultConverter = hasVisibleDefaultConverter(facade, scope, targetModule, featurePackage, eval);

        PsiClass stepAnnClass = facade.findClass(STEP, scope);
        List<ParameterTypeSchema> paramTypeList = List.copyOf(parameterTypes.values());
        if (stepAnnClass == null) {
            return new Result(List.of(), paramTypeList, List.copyOf(docStringTypes), Map.of());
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
            PsiClass owner = method.getContainingClass();
            if (method.hasModifierProperty(PsiModifier.ABSTRACT) && owner != null && owner.isAnnotationType()) {
                continue;
            }
            if (!isVisible(owner, facade, targetModule, featurePackage, eval)) {
                continue;
            }
            List<Map<String, Object>> bindings = stepBindings(method, stepCarriers, eval);
            if (bindings.isEmpty()) {
                continue;
            }
            boolean methodDeprecated = method.hasAnnotation(JavaPsiAnnotationHelper.DEPRECATED);
            String ownerName = classNameOf(owner);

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
                ArgumentSignature signature = extractSignature(method, kind, pattern, patternKind, paramTypeList,
                        dataTableReturnTypes, docStringReturnTypes, hasDefaultConverter);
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
                paramTypeList,
                List.copyOf(docStringTypes),
                Map.copyOf(targets));
    }

    private static Set<PsiClass> discoverStepCarriers(PsiClass stepClass, GlobalSearchScope scope) {
        Set<PsiClass> carriers = new LinkedHashSet<>();
        carriers.add(stepClass);
        Deque<PsiClass> queue = new ArrayDeque<>();
        queue.add(stepClass);
        while (!queue.isEmpty()) {
            int size = queue.size();
            for (int i = 0; i < size; i++) {
                PsiClass current = queue.poll();
                for (PsiClass found : AnnotatedElementsSearch.searchPsiClasses(current, scope).findAll()) {
                    if (found.isAnnotationType() && carriers.add(found)) {
                        queue.add(found);
                    }
                }
            }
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
        PsiAnnotation directStep = annClass.getAnnotation(STEP);
        if (directStep != null) {
            return JavaPsiAnnotationHelper.readAnnotationAttributes(directStep, eval);
        }
        if (!visited.add(annClass)) {
            return null;
        }
        try {
            Map<String, Object> nearest = null;
            int nearestDepth = Integer.MAX_VALUE;
            for (PsiAnnotation meta : annClass.getAnnotations()) {
                PsiClass metaClass = meta.resolveAnnotationType();
                if (metaClass == null || !carriers.contains(metaClass)) {
                    continue;
                }
                int depth = stepDepth(metaClass, carriers, new HashSet<>(visited));
                if (depth < nearestDepth) {
                    Map<String, Object> inherited = resolveMetaStepDefaults(
                            metaClass, carriers, eval, new HashSet<>(visited));
                    if (inherited != null) {
                        nearestDepth = depth;
                        Map<String, Object> merged = new LinkedHashMap<>(inherited);
                        JavaPsiAnnotationHelper.applyAliasForOverrides(meta, STEP, merged, eval);
                        nearest = merged;
                    }
                }
            }
            return nearest;
        } finally {
            visited.remove(annClass);
        }
    }

    private static int stepDepth(PsiClass type, Set<PsiClass> carriers, Set<PsiClass> visiting) {
        if (type.getAnnotation(STEP) != null) {
            return 0;
        }
        if (!visiting.add(type)) {
            return Integer.MAX_VALUE;
        }
        try {
            int best = Integer.MAX_VALUE;
            for (PsiAnnotation meta : type.getAnnotations()) {
                PsiClass metaClass = meta.resolveAnnotationType();
                if (metaClass != null && carriers.contains(metaClass)) {
                    int below = stepDepth(metaClass, carriers, visiting);
                    if (below != Integer.MAX_VALUE) {
                        best = Math.min(best, below + 1);
                    }
                }
            }
            return best;
        } finally {
            visiting.remove(type);
        }
    }

    private static void readParameterTypes(JavaPsiFacade facade,
                                           GlobalSearchScope scope,
                                           @Nullable Module targetModule,
                                           @Nullable String featurePackage,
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
            if (!isVisible(method.getContainingClass(), facade, targetModule, featurePackage, eval)) {
                continue;
            }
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
                                           @Nullable Module targetModule,
                                           @Nullable String featurePackage,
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
            if (!isVisible(method.getContainingClass(), facade, targetModule, featurePackage, eval)) {
                continue;
            }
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

    private static boolean hasVisibleDefaultConverter(JavaPsiFacade facade,
                                                      GlobalSearchScope scope,
                                                      @Nullable Module targetModule,
                                                      @Nullable String featurePackage,
                                                      PsiConstantEvaluationHelper eval) {
        PsiClass annClass = facade.findClass(DEFAULT_CONVERTER, scope);
        if (annClass == null) {
            return false;
        }
        for (PsiMethod method : AnnotatedElementsSearch.searchPsiMethods(annClass, scope).findAll()) {
            if (isVisible(method.getContainingClass(), facade, targetModule, featurePackage, eval)) {
                return true;
            }
        }
        return false;
    }

    static boolean isVisibleToModule(@Nullable PsiClass owner,
                                     @NotNull JavaPsiFacade facade,
                                     @Nullable Module targetModule,
                                     @NotNull PsiConstantEvaluationHelper eval) {
        return isVisible(owner, facade, targetModule, null, eval);
    }

    static boolean isVisible(@Nullable PsiClass owner,
                             @NotNull JavaPsiFacade facade,
                             @Nullable Module targetModule,
                             @Nullable String featurePackage,
                             @NotNull PsiConstantEvaluationHelper eval) {
        if (owner == null) {
            return true;
        }
        Glue.Visibility visibility = resolveVisibility(owner, facade, eval);
        if (visibility == Glue.Visibility.LIBRARY) {
            return true;
        }
        Module ownerModule = ModuleUtilCore.findModuleForPsiElement(owner);
        boolean sameModule = targetModule == null || isSameBuildModule(targetModule, ownerModule);
        if (!sameModule) {
            return false;
        }
        if (visibility == Glue.Visibility.PACKAGE) {
            String ownerPackage = owner.getContainingFile() instanceof PsiClassOwner classOwner
                    ? classOwner.getPackageName()
                    : null;
            return featurePackage != null && ownerPackage != null && featurePackage.equals(ownerPackage);
        }
        return true;
    }

    private static boolean isSameBuildModule(@NotNull Module targetModule, @Nullable Module ownerModule) {
        if (ownerModule == null) {
            return false;
        }
        if (targetModule.equals(ownerModule)) {
            return true;
        }
        try {
            String targetPath = ExternalSystemApiUtil.getExternalProjectPath(targetModule);
            String ownerPath = ExternalSystemApiUtil.getExternalProjectPath(ownerModule);
            return targetPath != null && targetPath.equals(ownerPath);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static @NotNull Glue.Visibility resolveVisibility(@NotNull PsiClass owner,
                                                            @NotNull JavaPsiFacade facade,
                                                            @NotNull PsiConstantEvaluationHelper eval) {
        for (PsiClass current = owner; current != null; current = current.getContainingClass()) {
            PsiAnnotation classGlue = current.getAnnotation(GLUE);
            if (classGlue != null) {
                return glueVisibility(classGlue, eval);
            }
        }
        PsiFile file = owner.getContainingFile();
        PsiDirectory dir = file != null ? file.getContainingDirectory() : null;
        if (dir != null) {
            Glue.Visibility dirVisibility = packageInfoVisibility(dir, eval);
            if (dirVisibility != null) {
                return dirVisibility;
            }
        }
        if (file instanceof PsiClassOwner classOwner) {
            String pkgName = classOwner.getPackageName();
            if (!pkgName.isEmpty()) {
                PsiPackage pkg = facade.findPackage(pkgName);
                if (pkg != null) {
                    Module ownerModule = ModuleUtilCore.findModuleForPsiElement(owner);
                    if (ownerModule != null) {
                        for (PsiDirectory pkgDir : pkg.getDirectories(GlobalSearchScope.moduleScope(ownerModule))) {
                            Glue.Visibility dirVisibility = packageInfoVisibility(pkgDir, eval);
                            if (dirVisibility != null) {
                                return dirVisibility;
                            }
                        }
                    } else {
                        PsiModifierList pkgMods = pkg.getAnnotationList();
                        PsiAnnotation pkgGlue = pkgMods != null ? pkgMods.findAnnotation(GLUE) : null;
                        if (pkgGlue != null) {
                            return glueVisibility(pkgGlue, eval);
                        }
                    }
                }
            }
        }
        return Glue.Visibility.PROJECT;
    }

    private static @Nullable Glue.Visibility packageInfoVisibility(@NotNull PsiDirectory dir,
                                                                   @NotNull PsiConstantEvaluationHelper eval) {
        if (!(dir.findFile("package-info.java") instanceof PsiJavaFile pkgFile)) {
            return null;
        }
        PsiPackageStatement stmt = pkgFile.getPackageStatement();
        PsiModifierList list = stmt != null ? stmt.getAnnotationList() : null;
        PsiAnnotation pkgGlue = list != null ? list.findAnnotation(GLUE) : null;
        return pkgGlue != null ? glueVisibility(pkgGlue, eval) : null;
    }

    private static @NotNull Glue.Visibility glueVisibility(@NotNull PsiAnnotation glueAnnotation,
                                                           @NotNull PsiConstantEvaluationHelper eval) {
        Object visibility = JavaPsiAnnotationHelper.evaluate(glueAnnotation.findAttributeValue("visibility"), eval);
        if (visibility instanceof String s) {
            try {
                return Glue.Visibility.valueOf(s);
            } catch (IllegalArgumentException ignored) {
                // fallback below while editing Java source
            }
        }
        return Glue.Visibility.PROJECT;
    }

    private record ArgumentSignature(List<StepType.Parameter> parameters, StepType.Argument argument) {}

    private static ArgumentSignature extractSignature(PsiMethod method,
                                                      StepType.Kind kind,
                                                      String pattern,
                                                      StepType.PatternKind patternKind,
                                                      List<ParameterTypeSchema> paramTypeList,
                                                      Set<String> dataTableReturnTypes,
                                                      Set<String> docStringReturnTypes,
                                                      boolean hasDefaultConverter) {
        PsiParameter[] params = method.getParameterList().getParameters();
        if (params.length == 0) {
            return new ArgumentSignature(List.of(), StepType.Argument.NONE);
        }
        PsiParameter lastParam = params[params.length - 1];
        StepType.Argument argument = StepType.Argument.NONE;
        int captureCount = params.length;
        String lastCanonical = normalizedCanonicalType(lastParam.getType());
        if (lastParam.hasAnnotation(TRANSPOSE) || DATA_TABLE.equals(lastCanonical)) {
            argument = StepType.Argument.DATA_TABLE;
            captureCount--;
        } else if (DOC_STRING.equals(lastCanonical)) {
            argument = StepType.Argument.DOC_STRING;
            captureCount--;
        } else {
            boolean isTable = dataTableReturnTypes.contains(lastCanonical);
            boolean isDoc = docStringReturnTypes.contains(lastCanonical);
            if (isTable && isDoc) {
                argument = StepType.Argument.ANY;
                captureCount--;
            } else if (isTable) {
                argument = StepType.Argument.DATA_TABLE;
                captureCount--;
            } else if (isDoc) {
                argument = StepType.Argument.DOC_STRING;
                captureCount--;
            } else if (hasDefaultConverter) {
                int patternCaptures = patternCaptureCount(kind, pattern, patternKind, paramTypeList);
                if (patternCaptures >= 0 && params.length == patternCaptures + 1) {
                    argument = StepType.Argument.ANY;
                    captureCount--;
                }
            }
        }
        List<StepType.Parameter> list = new ArrayList<>(captureCount);
        for (int i = 0; i < captureCount; i++) {
            String name = params[i].getName();
            String type = params[i].getType().getPresentableText();
            list.add(StepType.Parameter.of(name, type));
        }
        return new ArgumentSignature(List.copyOf(list), argument);
    }

    private static int patternCaptureCount(StepType.Kind kind,
                                         String pattern,
                                         StepType.PatternKind patternKind,
                                         List<ParameterTypeSchema> paramTypeList) {
        try {
            StepType probe = new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", "");
            return StepMatcher.captures(probe, paramTypeList).size();
        } catch (IllegalArgumentException ignored) {
            return -1;
        }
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
