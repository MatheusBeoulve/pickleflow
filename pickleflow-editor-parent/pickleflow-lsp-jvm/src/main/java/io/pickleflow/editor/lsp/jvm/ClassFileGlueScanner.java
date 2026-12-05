package io.pickleflow.editor.lsp.jvm;

import io.github.classgraph.AnnotationClassRef;
import io.github.classgraph.AnnotationEnumValue;
import io.github.classgraph.AnnotationInfo;
import io.github.classgraph.AnnotationParameterValue;
import io.github.classgraph.ArrayTypeSignature;
import io.github.classgraph.BaseTypeSignature;
import io.github.classgraph.ClassGraph;
import io.github.classgraph.ClassInfo;
import io.github.classgraph.ClassRefTypeSignature;
import io.github.classgraph.MethodInfo;
import io.github.classgraph.MethodParameterInfo;
import io.github.classgraph.PackageInfo;
import io.github.classgraph.ScanResult;
import io.github.classgraph.TypeSignature;
import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.gherkin.jvm.ClasspathVocabulary;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Scans compiled class roots without loading classes for {@code @Meta} tag types (via {@link ClasspathVocabulary})
 * and {@code pickleflow-glue-annotation-api} bindings ({@code @Step}, {@code @Step.List}, any annotation
 * meta-annotated with {@code @Step} and {@code @AliasFor}, {@code @ParameterType}, {@code @DataTableType}, and
 * {@code @DocStringType}), pairing each with its Java source location when available.
 */
public final class ClassFileGlueScanner {

    private static final String STEP = Step.class.getName();
    private static final String STEP_LIST = Step.List.class.getName();
    private static final String GLUE = Glue.class.getName();
    private static final String PARAMETER_TYPE = ParameterType.class.getName();
    private static final String DATA_TABLE_TYPE = DataTableType.class.getName();
    private static final String DOC_STRING_TYPE = DocStringType.class.getName();
    private static final String ALIAS_FOR = AliasFor.class.getName();
    private static final String DATA_TABLE = DataTable.class.getName();
    private static final String DOC_STRING = DocString.class.getName();
    private static final Set<String> NOT_CARRIERS = Set.of(
            Deprecated.class.getName(),
            FunctionalInterface.class.getName(),
            SafeVarargs.class.getName());

    private ClassFileGlueScanner() {}

    /**
     * Scans {@code classRoots} and resolves declaration locations against {@code sourceRoots}.
     *
     * @param classRoots  compiled class directories and jars to scan
     * @param sourceRoots Java source directories used for Go to Definition
     * @return the scanned glue snapshot
     */
    public static GlueSnapshot scan(Collection<Path> classRoots, List<Path> sourceRoots) {
        Objects.requireNonNull(classRoots, "classRoots");
        Objects.requireNonNull(sourceRoots, "sourceRoots");
        Set<Path> uniqueRoots = new LinkedHashSet<>();
        for (Path root : classRoots) {
            uniqueRoots.add(Objects.requireNonNull(root, "root").toAbsolutePath().normalize());
        }
        if (uniqueRoots.isEmpty()) {
            return GlueSnapshot.EMPTY;
        }

        ClasspathVocabulary.Scan tagScan = ClasspathVocabulary.scan(uniqueRoots);
        List<VocabularyProblem> problems = new ArrayList<>(tagScan.problems());
        Map<String, SourceLocation> tagLocations = new LinkedHashMap<>();
        for (TagType tagType : tagScan.vocabulary().tagTypes()) {
            String binaryClass = tagScan.tagClass(tagType.id()).orElse(tagType.id());
            JavaSourceLocator.findType(sourceRoots, binaryClass)
                    .ifPresent(loc -> tagLocations.put(tagType.id(), loc));
        }

        List<StepType> stepTypes = new ArrayList<>();
        Map<String, SourceLocation> stepLocations = new LinkedHashMap<>();
        Set<String> seenStepIds = new HashSet<>();
        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema def : ParameterTypeSchema.defaults()) {
            parameterTypes.put(def.placeholder(), def);
        }
        Set<String> claimedPlaceholders = new HashSet<>();
        Set<String> docStringKeys = new HashSet<>();
        List<String> docStringTypes = new ArrayList<>();
        Set<String> dataTableReturnTypes = new HashSet<>();
        Set<String> docStringReturnTypes = new HashSet<>();

        ClassGraph graph = new ClassGraph()
                .enableClassInfo()
                .enableMethodInfo()
                .enableAnnotationInfo()
                .ignoreClassVisibility()
                .ignoreMethodVisibility()
                .overrideClasspath(uniqueRoots);

        try (ScanResult result = graph.scan()) {
            List<ClassInfo> classes = new ArrayList<>(result.getAllClasses());
            classes.sort(Comparator.comparing(ClassInfo::getName));

            // Pass 1: collect @ParameterType, @DataTableType, and @DocStringType so step argument hints know return types.
            for (ClassInfo info : classes) {
                if (info.isAnnotation() || info.isInterface()) {
                    continue;
                }
                for (MethodInfo method : sortedMethods(info)) {
                    AnnotationInfo paramAnn = directAnnotation(method, PARAMETER_TYPE);
                    if (paramAnn != null) {
                        readParameterType(info, method, paramAnn, parameterTypes, claimedPlaceholders, problems);
                    }
                    AnnotationInfo tableAnn = directAnnotation(method, DATA_TABLE_TYPE);
                    if (tableAnn != null) {
                        recordReturnType(method, dataTableReturnTypes);
                    }
                    AnnotationInfo docAnn = directAnnotation(method, DOC_STRING_TYPE);
                    if (docAnn != null) {
                        readDocStringType(method, docAnn, docStringKeys, docStringTypes, docStringReturnTypes);
                    }
                }
            }

            // Pass 2: collect @Step, @Step.List, and any annotation meta-annotated with @Step.
            for (ClassInfo info : classes) {
                if (info.isAnnotation() || info.isInterface() || !isVisibleGlue(info)) {
                    continue;
                }
                for (MethodInfo method : sortedMethods(info)) {
                    List<Map<String, Object>> bindings = stepBindings(method);
                    if (bindings.isEmpty()) {
                        continue;
                    }
                    Optional<SourceLocation> sourceLoc = JavaSourceLocator.findMethod(
                            sourceRoots, info.getName(), method.getName(), method.getParameterInfo().length);
                    for (Map<String, Object> binding : bindings) {
                        String pattern = asString(binding.get("value"));
                        if (pattern.isEmpty()) {
                            problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID,
                                    info.getName() + "#" + method.getName(),
                                    "Step binding has an empty pattern"));
                            continue;
                        }
                        StepType.Kind kind = asStepKind(binding.get("kind"));
                        StepType.PatternKind patternKind = asPatternKind(binding.get("patternKind"));
                        String description = asString(binding.get("description"));
                        String deprecated = asString(binding.get("deprecated"));
                        if (deprecated.isEmpty() && directAnnotation(method, Deprecated.class.getName()) != null) {
                            deprecated = "Deprecated";
                        }

                        MethodSignature signature = extractSignature(method, dataTableReturnTypes, docStringReturnTypes);
                        String id = uniqueStepId(info.getName(), method.getName(), seenStepIds);
                        StepType stepType = new StepType(
                                id, kind, pattern, patternKind,
                                signature.parameters(), signature.argument(), description, deprecated);
                        stepTypes.add(stepType);
                        sourceLoc.ifPresent(loc -> stepLocations.put(id, loc));
                    }
                }
            }
        }

        GherkinVocabulary vocabulary = tagScan.vocabulary().toBuilder()
                .stepTypes(stepTypes)
                .replaceParameterTypes(parameterTypes.values())
                .docStringTypes(docStringTypes)
                .build();
        return new GlueSnapshot(vocabulary, stepLocations, tagLocations, problems, tagScan.fingerprint());
    }

    private static boolean isVisibleGlue(ClassInfo info) {
        File element = info.getClasspathElementFile();
        if (element == null || element.isDirectory()) {
            return true;
        }
        AnnotationInfo classGlue = directAnnotation(info, GLUE);
        if (classGlue != null) {
            return isLibraryVisibility(classGlue);
        }
        PackageInfo pkg = info.getPackageInfo();
        if (pkg != null) {
            AnnotationInfo pkgGlue = pkg.getAnnotationInfo(GLUE);
            if (pkgGlue != null) {
                return isLibraryVisibility(pkgGlue);
            }
        }
        return false;
    }

    private static boolean isLibraryVisibility(AnnotationInfo glueAnnotation) {
        Object visibility = annotationValues(glueAnnotation).get("visibility");
        if (visibility instanceof AnnotationEnumValue enumVal) {
            return Glue.Visibility.LIBRARY.name().equals(enumVal.getValueName());
        }
        return Glue.Visibility.LIBRARY.equals(visibility);
    }

    private static List<MethodInfo> sortedMethods(ClassInfo info) {
        List<MethodInfo> methods = new ArrayList<>(info.getDeclaredMethodInfo());
        methods.removeIf(method -> method.isSynthetic() || method.getName().startsWith("<"));
        methods.sort(Comparator.comparing(MethodInfo::getName).thenComparing(MethodInfo::getTypeDescriptorStr));
        return methods;
    }

    private static String uniqueStepId(String className, String methodName, Set<String> seen) {
        String base = className + "#" + methodName;
        if (seen.add(base)) {
            return base;
        }
        int suffix = 2;
        while (!seen.add(base + "#" + suffix)) {
            suffix++;
        }
        return base + "#" + suffix;
    }

    private static void readParameterType(ClassInfo owner,
                                          MethodInfo method,
                                          AnnotationInfo ann,
                                          Map<String, ParameterTypeSchema> parameterTypes,
                                          Set<String> claimedPlaceholders,
                                          List<VocabularyProblem> problems) {
        Map<String, Object> values = annotationValues(ann);
        String placeholder = asString(values.get("value"));
        List<String> regexps = asStringList(values.get("regexps"));
        int valueGroup = values.get("valueGroup") instanceof Number n ? n.intValue() : 0;
        String escape = asString(values.get("escape"));
        String description = asString(values.get("description"));
        String type = simpleTypeName(method.getTypeSignatureOrTypeDescriptor().getResultType());
        if (type.isEmpty()) {
            type = ParameterTypeSchema.ANY;
        }
        if (!claimedPlaceholders.add(placeholder)) {
            problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE,
                    owner.getName() + "#" + method.getName(),
                    "Duplicate @ParameterType placeholder: " + placeholder));
            return;
        }
        try {
            ParameterTypeSchema schema = new ParameterTypeSchema(
                    placeholder, regexps, valueGroup, escape, type, description);
            parameterTypes.put(placeholder, schema);
        } catch (IllegalArgumentException e) {
            problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID,
                    owner.getName() + "#" + method.getName(),
                    Objects.requireNonNullElse(e.getMessage(), e.toString())));
        }
    }

    private static void readDocStringType(MethodInfo method,
                                          AnnotationInfo ann,
                                          Set<String> docStringKeys,
                                          List<String> docStringTypes,
                                          Set<String> docStringReturnTypes) {
        for (String contentType : asStringList(annotationValues(ann).get("value"))) {
            if (!contentType.isBlank() && docStringKeys.add(contentType.strip().toLowerCase(Locale.ROOT))) {
                docStringTypes.add(contentType.strip());
            }
        }
        recordReturnType(method, docStringReturnTypes);
    }

    private static void recordReturnType(MethodInfo method, Set<String> target) {
        TypeSignature result = method.getTypeSignatureOrTypeDescriptor().getResultType();
        if (result instanceof ClassRefTypeSignature ref) {
            target.add(ref.getFullyQualifiedClassName());
        }
    }

    private record MethodSignature(List<StepType.Parameter> parameters, StepType.Argument argument) {}

    private static MethodSignature extractSignature(MethodInfo method,
                                                    Set<String> dataTableReturnTypes,
                                                    Set<String> docStringReturnTypes) {
        MethodParameterInfo[] params = method.getParameterInfo();
        if (params.length == 0) {
            return new MethodSignature(List.of(), StepType.Argument.NONE);
        }
        StepType.Argument argument = StepType.Argument.NONE;
        int captureCount = params.length;
        TypeSignature lastType = params[params.length - 1].getTypeSignatureOrTypeDescriptor();
        if (lastType instanceof ClassRefTypeSignature ref) {
            String fqcn = ref.getFullyQualifiedClassName();
            if (fqcn.equals(DATA_TABLE) || dataTableReturnTypes.contains(fqcn)) {
                argument = StepType.Argument.DATA_TABLE;
                captureCount--;
            } else if (fqcn.equals(DOC_STRING) || docStringReturnTypes.contains(fqcn)) {
                argument = StepType.Argument.DOC_STRING;
                captureCount--;
            }
        }
        List<StepType.Parameter> list = new ArrayList<>(captureCount);
        for (int i = 0; i < captureCount; i++) {
            String name = Objects.requireNonNullElse(params[i].getName(), "");
            String type = simpleTypeName(params[i].getTypeSignatureOrTypeDescriptor());
            list.add(StepType.Parameter.of(name, type));
        }
        return new MethodSignature(list, argument);
    }

    private record ResolvedStep(Map<String, Object> values,
                                String carrierName,
                                Map<String, String> aliasToStep) {}

    private static List<Map<String, Object>> stepBindings(MethodInfo method) {
        List<Map<String, Object>> bindings = new ArrayList<>();
        for (AnnotationInfo ann : method.getAnnotationInfo().directOnly()) {
            String name = ann.getName();
            if (name.equals(STEP)) {
                bindings.add(annotationValues(ann));
            } else if (name.equals(STEP_LIST)) {
                Object raw = annotationValues(ann).get("value");
                if (raw instanceof Object[] items) {
                    for (Object item : items) {
                        if (item instanceof AnnotationInfo inner) {
                            bindings.add(annotationValues(inner));
                        }
                    }
                }
            } else if (!isBuiltIn(name)) {
                Map<String, Object> composed = resolveComposedStep(ann);
                if (composed != null) {
                    bindings.add(composed);
                }
            }
        }
        return bindings;
    }

    private static @Nullable Map<String, Object> resolveComposedStep(AnnotationInfo ann) {
        ClassInfo annClass = ann.getClassInfo();
        if (annClass != null && !annClass.isExternalClass()) {
            ResolvedStep resolved = composedStep(annClass, new HashSet<>());
            if (resolved != null) {
                return overrideStep(resolved, annClass, annotationValues(ann));
            }
            return null;
        }
        Class<? extends Annotation> annType = loadAnnotationType(ann.getName());
        if (annType == null) {
            return null;
        }
        ResolvedStep resolved = composedStepByReflection(annType, new HashSet<>());
        if (resolved == null) {
            return null;
        }
        return overrideStepByReflection(resolved, annType, annotationValues(ann));
    }

    private static @Nullable ResolvedStep composedStep(ClassInfo info, Set<String> visiting) {
        AnnotationInfo direct = directAnnotation(info, STEP);
        if (direct != null) {
            return new ResolvedStep(annotationValues(direct), STEP, Map.of());
        }
        if (!visiting.add(info.getName())) {
            return null;
        }
        ResolvedStep best = null;
        int bestDepth = Integer.MAX_VALUE;
        for (AnnotationInfo carrier : info.getAnnotationInfo().directOnly()) {
            String carrierName = carrier.getName();
            if (isBuiltIn(carrierName)) {
                continue;
            }
            ClassInfo carrierInfo = carrier.getClassInfo();
            boolean inScan = carrierInfo != null && !carrierInfo.isExternalClass();
            int depth = inScan
                    ? stepDepth(carrierInfo, new HashSet<>(visiting))
                    : stepDepthByReflectionName(carrierName, new HashSet<>(visiting));
            if (depth >= bestDepth) {
                continue;
            }
            ResolvedStep underlying = inScan
                    ? composedStep(carrierInfo, new HashSet<>(visiting))
                    : composedStepByReflectionName(carrierName, new HashSet<>(visiting));
            if (underlying == null) {
                continue;
            }
            Map<String, Object> merged = inScan
                    ? overrideStep(underlying, carrierInfo, annotationValues(carrier))
                    : overrideStepByReflection(underlying, Objects.requireNonNull(loadAnnotationType(carrierName)),
                            annotationValues(carrier));
            Map<String, String> aliasMap = inScan
                    ? collectAliasMap(carrierInfo, underlying)
                    : collectAliasMapByReflection(Objects.requireNonNull(loadAnnotationType(carrierName)), underlying);
            bestDepth = depth;
            best = new ResolvedStep(merged, carrierName, aliasMap);
        }
        return best;
    }

    private static int stepDepth(ClassInfo info, Set<String> visiting) {
        if (directAnnotation(info, STEP) != null) {
            return 0;
        }
        if (!visiting.add(info.getName())) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (AnnotationInfo carrier : info.getAnnotationInfo().directOnly()) {
            String carrierName = carrier.getName();
            if (isBuiltIn(carrierName)) {
                continue;
            }
            ClassInfo carrierInfo = carrier.getClassInfo();
            int below = carrierInfo != null && !carrierInfo.isExternalClass()
                    ? stepDepth(carrierInfo, new HashSet<>(visiting))
                    : stepDepthByReflectionName(carrierName, new HashSet<>(visiting));
            if (below != Integer.MAX_VALUE) {
                best = Math.min(best, below + 1);
            }
        }
        return best;
    }

    private static @Nullable ResolvedStep composedStepByReflectionName(String name, Set<String> visiting) {
        Class<? extends Annotation> type = loadAnnotationType(name);
        return type != null ? composedStepByReflection(type, visiting) : null;
    }

    private static int stepDepthByReflectionName(String name, Set<String> visiting) {
        Class<? extends Annotation> type = loadAnnotationType(name);
        return type != null ? stepDepthByReflection(type, visiting) : Integer.MAX_VALUE;
    }

    private static @Nullable ResolvedStep composedStepByReflection(Class<? extends Annotation> type,
                                                                   Set<String> visiting) {
        Step direct = type.getDeclaredAnnotation(Step.class);
        if (direct != null) {
            return new ResolvedStep(reflectionValues(direct), STEP, Map.of());
        }
        if (!visiting.add(type.getName())) {
            return null;
        }
        ResolvedStep best = null;
        int bestDepth = Integer.MAX_VALUE;
        for (Annotation carrier : type.getDeclaredAnnotations()) {
            Class<? extends Annotation> carrierType = carrier.annotationType();
            if (isBuiltIn(carrierType.getName())) {
                continue;
            }
            int depth = stepDepthByReflection(carrierType, new HashSet<>(visiting));
            if (depth >= bestDepth) {
                continue;
            }
            ResolvedStep underlying = composedStepByReflection(carrierType, new HashSet<>(visiting));
            if (underlying == null) {
                continue;
            }
            Map<String, Object> merged = overrideStepByReflection(underlying, carrierType, reflectionValues(carrier));
            Map<String, String> aliasMap = collectAliasMapByReflection(carrierType, underlying);
            bestDepth = depth;
            best = new ResolvedStep(merged, carrierType.getName(), aliasMap);
        }
        return best;
    }

    private static int stepDepthByReflection(Class<? extends Annotation> type, Set<String> visiting) {
        if (type.getDeclaredAnnotation(Step.class) != null) {
            return 0;
        }
        if (!visiting.add(type.getName())) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (Annotation carrier : type.getDeclaredAnnotations()) {
            Class<? extends Annotation> carrierType = carrier.annotationType();
            if (!isBuiltIn(carrierType.getName())) {
                int below = stepDepthByReflection(carrierType, new HashSet<>(visiting));
                if (below != Integer.MAX_VALUE) {
                    best = Math.min(best, below + 1);
                }
            }
        }
        return best;
    }

    private static Map<String, Object> overrideStep(ResolvedStep underlying,
                                                    ClassInfo composed,
                                                    Map<String, Object> given) {
        Map<String, Object> stepValues = new LinkedHashMap<>(underlying.values());
        for (MethodInfo method : composed.getDeclaredMethodInfo()) {
            AnnotationInfo alias = method.getAnnotationInfo(ALIAS_FOR);
            if (alias == null || !given.containsKey(method.getName())) {
                continue;
            }
            Map<String, Object> aliasValues = annotationValues(alias);
            Object target = aliasValues.get("annotation");
            if (!(target instanceof AnnotationClassRef ref)) {
                continue;
            }
            String stepAttribute = resolveTargetStepAttribute(
                    ref.getName(), asString(aliasValues.get("attribute")), method.getName(), underlying);
            if (stepAttribute != null) {
                stepValues.put(stepAttribute, given.get(method.getName()));
            }
        }
        return stepValues;
    }

    private static Map<String, Object> overrideStepByReflection(ResolvedStep underlying,
                                                                Class<? extends Annotation> composed,
                                                                Map<String, Object> given) {
        Map<String, Object> stepValues = new LinkedHashMap<>(underlying.values());
        for (Method method : composed.getDeclaredMethods()) {
            AliasFor alias = method.getDeclaredAnnotation(AliasFor.class);
            if (alias == null) {
                continue;
            }
            Object value = given.containsKey(method.getName())
                    ? given.get(method.getName())
                    : method.getDefaultValue();
            if (value == null) {
                continue;
            }
            String stepAttribute = resolveTargetStepAttribute(
                    alias.annotation().getName(), alias.attribute(), method.getName(), underlying);
            if (stepAttribute != null) {
                stepValues.put(stepAttribute, value);
            }
        }
        return stepValues;
    }

    private static Map<String, String> collectAliasMap(ClassInfo composed, ResolvedStep underlying) {
        Map<String, String> map = new HashMap<>();
        for (MethodInfo method : composed.getDeclaredMethodInfo()) {
            AnnotationInfo alias = method.getAnnotationInfo(ALIAS_FOR);
            if (alias == null) {
                continue;
            }
            Map<String, Object> aliasValues = annotationValues(alias);
            Object target = aliasValues.get("annotation");
            if (!(target instanceof AnnotationClassRef ref)) {
                continue;
            }
            String stepAttr = resolveTargetStepAttribute(
                    ref.getName(), asString(aliasValues.get("attribute")), method.getName(), underlying);
            if (stepAttr != null) {
                map.put(method.getName(), stepAttr);
            }
        }
        return map;
    }

    private static Map<String, String> collectAliasMapByReflection(Class<? extends Annotation> composed,
                                                                   ResolvedStep underlying) {
        Map<String, String> map = new HashMap<>();
        for (Method method : composed.getDeclaredMethods()) {
            AliasFor alias = method.getDeclaredAnnotation(AliasFor.class);
            if (alias == null) {
                continue;
            }
            String stepAttr = resolveTargetStepAttribute(
                    alias.annotation().getName(), alias.attribute(), method.getName(), underlying);
            if (stepAttr != null) {
                map.put(method.getName(), stepAttr);
            }
        }
        return map;
    }

    private static @Nullable String resolveTargetStepAttribute(String targetAnnotation,
                                                               String explicitAttribute,
                                                               String methodName,
                                                               ResolvedStep underlying) {
        String targetAttr = explicitAttribute.isEmpty() ? methodName : explicitAttribute;
        if (targetAnnotation.equals(STEP)) {
            return targetAttr;
        }
        if (targetAnnotation.equals(underlying.carrierName())) {
            return underlying.aliasToStep().get(targetAttr);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static @Nullable Class<? extends Annotation> loadAnnotationType(String name) {
        try {
            Class<?> loaded = Class.forName(name, false, ClassFileGlueScanner.class.getClassLoader());
            return loaded.isAnnotation() ? (Class<? extends Annotation>) loaded : null;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return null;
        }
    }

    private static Map<String, Object> reflectionValues(Annotation annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Method method : annotation.annotationType().getDeclaredMethods()) {
            if (method.getParameterCount() > 0 || method.isSynthetic() || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            try {
                Object value = method.invoke(annotation);
                if (value != null) {
                    values.put(method.getName(), value);
                }
            } catch (IllegalAccessException | InvocationTargetException ignored) {
                // unreadable attribute on annotation outside exported modules
            }
        }
        return values;
    }

    private static @Nullable AnnotationInfo directAnnotation(ClassInfo info, String name) {
        for (AnnotationInfo ann : info.getAnnotationInfo().directOnly()) {
            if (ann.getName().equals(name)) {
                return ann;
            }
        }
        return null;
    }

    private static @Nullable AnnotationInfo directAnnotation(MethodInfo info, String name) {
        for (AnnotationInfo ann : info.getAnnotationInfo().directOnly()) {
            if (ann.getName().equals(name)) {
                return ann;
            }
        }
        return null;
    }

    private static Map<String, Object> annotationValues(AnnotationInfo annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (AnnotationParameterValue parameter : annotation.getParameterValues(true)) {
            values.put(parameter.getName(), parameter.getValue());
        }
        return values;
    }

    private static boolean isBuiltIn(String name) {
        return name.startsWith("java.lang.annotation.") || NOT_CARRIERS.contains(name);
    }

    private static String asString(@Nullable Object value) {
        return value instanceof String s ? s : "";
    }

    private static List<String> asStringList(@Nullable Object value) {
        if (!(value instanceof Object[] arr)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(arr.length);
        for (Object item : arr) {
            if (item instanceof String s) {
                out.add(s);
            }
        }
        return out;
    }

    private static StepType.Kind asStepKind(@Nullable Object value) {
        if (value instanceof AnnotationEnumValue enumVal) {
            return StepType.Kind.valueOf(enumVal.getValueName());
        }
        if (value instanceof StepType.Kind kind) {
            return kind;
        }
        return StepType.Kind.ANY;
    }

    private static StepType.PatternKind asPatternKind(@Nullable Object value) {
        if (value instanceof AnnotationEnumValue enumVal) {
            return StepType.PatternKind.valueOf(enumVal.getValueName());
        }
        if (value instanceof StepType.PatternKind patternKind) {
            return patternKind;
        }
        return StepType.PatternKind.EXPRESSION;
    }

    private static String simpleTypeName(@Nullable TypeSignature signature) {
        return switch (signature) {
            case null -> "";
            case BaseTypeSignature base -> base.getTypeStr();
            case ClassRefTypeSignature ref -> {
                String fqcn = ref.getFullyQualifiedClassName();
                int dot = fqcn.lastIndexOf('.');
                yield dot >= 0 && dot + 1 < fqcn.length() ? fqcn.substring(dot + 1) : fqcn;
            }
            case ArrayTypeSignature array -> simpleTypeName(array.getElementTypeSignature()) + "[]";
            default -> "";
        };
    }
}
