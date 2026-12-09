package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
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
import com.intellij.psi.PsiRecordComponent;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableStep;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DefaultConverter;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Transpose;
import io.pickleflow.glue.annotation.api.Where;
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
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Scans live IntelliJ Java PSI (uncompiled sources + library dependencies) for {@code @Step}, {@code @Given},
 * {@code @When}, {@code @Then}, composed step annotations, {@code @ParameterType}, {@code @DataTableType}, and
 * {@code @DocStringType}.
 */
final class JavaPsiStepReader {

    static final String GLUE = Glue.class.getName();
    static final String STEP = Step.class.getName();
    static final String STEP_LIST = Step.List.class.getCanonicalName();
    static final String WHERE = Where.class.getName();
    static final String PARAMETER_TYPE = ParameterType.class.getName();
    static final String DATA_TABLE_TYPE = DataTableType.class.getName();
    static final String DOC_STRING_TYPE = DocStringType.class.getName();
    static final String DEFAULT_CONVERTER = DefaultConverter.class.getName();
    static final String TRANSPOSE = Transpose.class.getName();
    static final String DATA_TABLE = DataTable.class.getName();
    static final String DOC_STRING = DocString.class.getName();

    private static final Set<String> IGNORED_RETURN_TYPES = Set.of(
            Void.class.getName(), "void");

    record Result(
            @NotNull List<StepType> stepTypes,
            @NotNull Collection<ParameterTypeSchema> parameterTypes,
            @NotNull List<String> docStringTypes,
            @NotNull Map<String, PsiMethod> targets,
            @NotNull List<GherkinUnavailableStep> unavailableSteps,
            @NotNull List<GherkinUnavailableDocStringType> unavailableDocStringTypes) {}

    /** What a converter method converts. */
    enum ConverterKind { PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT }

    /**
     * A converter method and its reach.
     *
     * @param parameterType the parameter type a {@code @ParameterType} declares, else {@code null}
     * @param returnType    the canonical type it converts into, empty if none
     * @param contentTypes  the DocString content types a {@code @DocStringType} converts, as written
     */
    record Converter(@NotNull ConverterKind kind,
                     @NotNull PsiMethod method,
                     @NotNull JavaGlueReach reach,
                     @Nullable ParameterTypeSchema parameterType,
                     @NotNull String returnType,
                     @NotNull List<String> contentTypes) {

        /** @return {@code Class.method}, for a person */
        @NotNull String label() {
            return JavaPsiStepReader.label(method);
        }
    }

    /**
     * The converters some glue or feature may use: the parameter types step patterns are read with, the types a
     * trailing table or DocString converts into, and the DocString content types.
     */
    record Converters(@NotNull List<ParameterTypeSchema> parameterTypes,
                      @NotNull Set<String> dataTableTypes,
                      @NotNull Set<String> docStringTypes,
                      @NotNull List<String> contentTypes,
                      boolean defaultConverter) {

        /**
         * @param all    every converter, in declaration order
         * @param usable which of them apply
         * @return the applying ones: the built-in parameter types, replaced by the first declaration of a placeholder
         */
        static @NotNull Converters of(@NotNull List<Converter> all, @NotNull Predicate<Converter> usable) {
            Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
            for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
                parameterTypes.put(builtIn.placeholder(), builtIn);
            }
            Set<String> claimed = new HashSet<>();
            Set<String> dataTableTypes = new HashSet<>();
            Set<String> docStringTypes = new HashSet<>();
            List<String> contentTypes = new ArrayList<>();
            Set<String> contentKeys = new HashSet<>();
            boolean defaultConverter = false;
            for (Converter converter : all) {
                if (!usable.test(converter)) {
                    continue;
                }
                switch (converter.kind()) {
                    case PARAMETER_TYPE -> {
                        ParameterTypeSchema schema = Objects.requireNonNull(converter.parameterType());
                        if (claimed.add(schema.placeholder())) {
                            parameterTypes.put(schema.placeholder(), schema);
                        }
                    }
                    case DATA_TABLE_TYPE -> addReturnType(converter, dataTableTypes);
                    case DOC_STRING_TYPE -> {
                        addReturnType(converter, docStringTypes);
                        for (String contentType : converter.contentTypes()) {
                            if (contentKeys.add(contentType.toLowerCase(Locale.ROOT))) {
                                contentTypes.add(contentType);
                            }
                        }
                    }
                    case DEFAULT -> defaultConverter = true;
                }
            }
            return new Converters(List.copyOf(parameterTypes.values()), Set.copyOf(dataTableTypes),
                    Set.copyOf(docStringTypes), List.copyOf(contentTypes), defaultConverter);
        }

        private static void addReturnType(Converter converter, Set<String> types) {
            if (!converter.returnType().isEmpty()) {
                types.add(converter.returnType());
            }
        }
    }

    /**
     * How a step definition's pattern and trailing argument are read: with the converters that serve it, and, where
     * its author used a converter that exists but cannot serve it, with that one, so the step is still recognized.
     *
     * @param broken why the definition cannot be used, or {@code null} when every converter it needs serves it
     * @param fixes  edits that would make the converters it needs serve it
     */
    private record Binding(List<ParameterTypeSchema> parameterTypes,
                           Set<String> dataTableTypes,
                           Set<String> docStringTypes,
                           boolean defaultConverter,
                           @Nullable String broken,
                           List<IntentionAction> fixes) {}

    private JavaPsiStepReader() {}

    /**
     * Reads the glue {@code scope} holds for a feature of {@code targetModule} in {@code featurePackage}: what the
     * feature can use, closest glue first, and what exists but it cannot use, with why.
     */
    static @NotNull Result scan(@NotNull Project project,
                                @NotNull GlobalSearchScope scope,
                                @Nullable Module targetModule,
                                @Nullable String featurePackage,
                                @NotNull List<TagType> tagTypes) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(eval);
        Map<String, TagType> tagTypesById = new HashMap<>(tagTypes.size());
        for (TagType tagType : tagTypes) {
            tagTypesById.put(tagType.id(), tagType);
        }

        List<Converter> converters = readConverters(facade, scope, eval);
        Converters forFeature = Converters.of(converters,
                converter -> converter.reach().reaches(targetModule, featurePackage));
        List<GherkinUnavailableDocStringType> unavailableDocStringTypes =
                unavailableContentTypes(converters, forFeature, targetModule, featurePackage);

        PsiClass stepAnnClass = facade.findClass(STEP, scope);
        if (stepAnnClass == null) {
            return new Result(List.of(), forFeature.parameterTypes(), forFeature.contentTypes(), Map.of(), List.of(),
                    unavailableDocStringTypes);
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
        sortedMethods.sort(Comparator.comparing(JavaPsiStepReader::methodKey));

        record Available(StepType stepType, int closeness) {}

        List<Available> available = new ArrayList<>();
        List<GherkinUnavailableStep> unavailable = new ArrayList<>();
        Map<String, PsiMethod> targets = new LinkedHashMap<>();
        Set<String> seenIds = new HashSet<>();

        for (PsiMethod method : sortedMethods) {
            PsiClass owner = method.getContainingClass();
            if (method.hasModifierProperty(PsiModifier.ABSTRACT) && owner != null && owner.isAnnotationType()) {
                continue;
            }
            List<Map<String, Object>> bindings = stepBindings(method, model);
            if (bindings.isEmpty()) {
                continue;
            }
            JavaGlueReach stepReach = JavaGlueReach.of(owner, facade, eval);
            String notReaching = stepReach.whyNotReaching(targetModule, featurePackage);
            Converters serving = Converters.of(converters, converter -> converter.reach().covers(stepReach));
            boolean methodDeprecated = method.hasAnnotation(JavaPsiAnnotationHelper.DEPRECATED);
            String ownerName = owner != null ? JavaPsiAnnotationModel.classId(owner) : "";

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
                Binding bound = bind(method, stepReach, pattern, patternKind, serving, converters);
                ArgumentSignature signature = extractSignature(method, kind, pattern, patternKind,
                        bound.parameterTypes(), bound.dataTableTypes(), bound.docStringTypes(),
                        bound.defaultConverter());
                String id = uniqueStepId(ownerName, method.getName(), seenIds);
                String where = stepWhere(method, owner, facade, model, eval, tagTypesById);
                StepType stepType;
                try {
                    stepType = new StepType(id, kind, pattern, patternKind, signature.parameters(),
                            signature.argument(), description, deprecated, where, signature.table());
                } catch (IllegalArgumentException ignored) {
                    // ignore incomplete/invalid step regex or expression while user edits Java source
                    continue;
                }
                if (notReaching != null) {
                    List<IntentionAction> fixes = new ArrayList<>();
                    Glue.Visibility reaching = stepReach.visibilityReaching(targetModule);
                    if (owner != null && stepReach.module() != null && reaching != null) {
                        fixes.add(JavaGlueVisibilityFix.of(owner, reaching));
                    }
                    unavailable.add(new GherkinUnavailableStep(stepType, bound.parameterTypes(),
                            new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                                    label(method) + " " + notReaching, fixes)));
                } else if (bound.broken() != null) {
                    unavailable.add(new GherkinUnavailableStep(stepType, bound.parameterTypes(),
                            new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.BROKEN, bound.broken(),
                                    bound.fixes())));
                } else {
                    available.add(new Available(stepType, stepReach.closeness()));
                    targets.put(id, method);
                }
            }
        }

        // closest glue first: package glue, then project glue, then library glue, each in declaration order
        available.sort(Comparator.comparingInt(Available::closeness));
        return new Result(
                available.stream().map(Available::stepType).toList(),
                forFeature.parameterTypes(),
                forFeature.contentTypes(),
                Map.copyOf(targets),
                List.copyOf(unavailable),
                unavailableDocStringTypes);
    }

    /**
     * The converters {@code module} sees (its own, its dependencies' and its libraries'), cached until Java code, the
     * project's roots, or indexing change.
     */
    static @NotNull List<Converter> readConverters(@NotNull Module module) {
        Project project = module.getProject();
        return CachedValuesManager.getManager(project).getCachedValue(module, () -> {
            JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
            return CachedValueProvider.Result.create(
                    readConverters(facade, GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true),
                            facade.getConstantEvaluationHelper()),
                    JavaPsiGlueContributor.glueTracker(project));
        });
    }

    /**
     * Every converter method {@code scope} holds, each kind in a stable order.
     */
    static @NotNull List<Converter> readConverters(@NotNull JavaPsiFacade facade,
                                                   @NotNull GlobalSearchScope scope,
                                                   @NotNull PsiConstantEvaluationHelper eval) {
        List<Converter> converters = new ArrayList<>();
        Map<ConverterKind, String> annotations = new LinkedHashMap<>();
        annotations.put(ConverterKind.PARAMETER_TYPE, PARAMETER_TYPE);
        annotations.put(ConverterKind.DATA_TABLE_TYPE, DATA_TABLE_TYPE);
        annotations.put(ConverterKind.DOC_STRING_TYPE, DOC_STRING_TYPE);
        annotations.put(ConverterKind.DEFAULT, DEFAULT_CONVERTER);
        for (Map.Entry<ConverterKind, String> entry : annotations.entrySet()) {
            PsiClass annotationClass = facade.findClass(entry.getValue(), scope);
            if (annotationClass == null) {
                continue;
            }
            List<PsiMethod> methods = new ArrayList<>(
                    AnnotatedElementsSearch.searchPsiMethods(annotationClass, scope).findAll());
            methods.sort(Comparator.comparing(JavaPsiStepReader::methodKey));
            for (PsiMethod method : methods) {
                Converter converter = converter(entry.getKey(), entry.getValue(), method, facade, eval);
                if (converter != null) {
                    converters.add(converter);
                }
            }
        }
        return List.copyOf(converters);
    }

    private static @Nullable Converter converter(ConverterKind kind,
                                                 String annotationName,
                                                 PsiMethod method,
                                                 JavaPsiFacade facade,
                                                 PsiConstantEvaluationHelper eval) {
        PsiAnnotation annotation = method.getAnnotation(annotationName);
        if (annotation == null) {
            return null;
        }
        PsiType returned = method.getReturnType();
        String returnType = returned != null ? returned.getCanonicalText() : "";
        if (IGNORED_RETURN_TYPES.contains(returnType)) {
            returnType = "";
        }
        JavaGlueReach reach = JavaGlueReach.of(method.getContainingClass(), facade, eval);
        ParameterTypeSchema parameterType = null;
        List<String> contentTypes = List.of();
        if (kind == ConverterKind.PARAMETER_TYPE) {
            Map<String, Object> values = JavaPsiAnnotationHelper.readAnnotationAttributes(annotation, eval);
            String placeholder = JavaPsiAnnotationHelper.stringOrEmpty(values.get("value"));
            List<String> regexps = JavaPsiAnnotationHelper.asStringList(values.get("regexps"));
            if (placeholder.isEmpty() || regexps.isEmpty()) {
                return null;
            }
            String typeName = returned != null ? returned.getPresentableText() : ParameterTypeSchema.ANY;
            parameterType = parameterTypeSchema(placeholder, regexps, values, typeName);
            if (parameterType == null) {
                return null;
            }
        } else if (kind == ConverterKind.DOC_STRING_TYPE) {
            Object raw = JavaPsiAnnotationHelper.evaluate(annotation.findAttributeValue("value"), eval);
            List<String> types = new ArrayList<>();
            for (String contentType : JavaPsiAnnotationHelper.asStringList(raw)) {
                String stripped = contentType.strip();
                if (!stripped.isEmpty()) {
                    types.add(stripped);
                }
            }
            contentTypes = List.copyOf(types);
        }
        return new Converter(kind, method, reach, parameterType, returnType, contentTypes);
    }

    /**
     * Reads a step definition with the converters that serve it, falling back to converters that exist but do not
     * serve it, as the processor would refuse.
     */
    private static Binding bind(PsiMethod method,
                                JavaGlueReach stepReach,
                                String pattern,
                                StepType.PatternKind patternKind,
                                Converters serving,
                                List<Converter> all) {
        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema type : serving.parameterTypes()) {
            parameterTypes.put(type.placeholder(), type);
        }
        Set<String> dataTableTypes = new HashSet<>(serving.dataTableTypes());
        Set<String> docStringTypes = new HashSet<>(serving.docStringTypes());
        List<String> problems = new ArrayList<>();
        Map<PsiClass, IntentionAction> fixes = new LinkedHashMap<>();

        if (patternKind == StepType.PatternKind.EXPRESSION) {
            for (String placeholder : placeholders(pattern, all)) {
                if (parameterTypes.containsKey(placeholder)) {
                    continue;
                }
                Converter outside = firstConverter(all, converter -> converter.kind() == ConverterKind.PARAMETER_TYPE
                        && Objects.requireNonNull(converter.parameterType()).placeholder().equals(placeholder));
                if (outside == null) {
                    // no such parameter type at all: the pattern is wrong, which the Java editor reports
                    continue;
                }
                parameterTypes.put(placeholder, outside.parameterType());
                problems.add(placeholder + " is converted by " + outside.label() + ", which " + cannotServe(outside,
                        stepReach));
                addFix(fixes, outside, stepReach);
            }
        }

        TrailingOutOfCover trailing = trailingOutOfCover(method, pattern, patternKind,
                List.copyOf(parameterTypes.values()), dataTableTypes, docStringTypes, serving.defaultConverter(), all,
                stepReach);
        if (trailing != null) {
            (trailing.converter().kind() == ConverterKind.DATA_TABLE_TYPE ? dataTableTypes : docStringTypes)
                    .add(trailing.converter().returnType());
            problems.add(trailing.reason());
            addFix(fixes, trailing.converter(), stepReach);
        }

        String broken = problems.isEmpty()
                ? null
                : label(method) + ": " + String.join("; ", problems);
        return new Binding(List.copyOf(parameterTypes.values()), Set.copyOf(dataTableTypes),
                Set.copyOf(docStringTypes), serving.defaultConverter(), broken, List.copyOf(fixes.values()));
    }

    /**
     * A step definition's trailing table or DocString parameter whose type only a converter that cannot serve the
     * step converts.
     *
     * @param reason why, for a person to read
     */
    record TrailingOutOfCover(@NotNull PsiParameter parameter, @NotNull Converter converter, @NotNull String reason) {}

    /**
     * @param parameterTypes the parameter types the pattern is read with
     * @param dataTableTypes the types tables convert into for the step
     * @param docStringTypes the types DocStrings convert into for the step
     * @return the trailing parameter only a converter that cannot serve the step converts, or {@code null}
     */
    static @Nullable TrailingOutOfCover trailingOutOfCover(@NotNull PsiMethod method,
                                                          @NotNull String pattern,
                                                          StepType.PatternKind patternKind,
                                                          @NotNull List<ParameterTypeSchema> parameterTypes,
                                                          @NotNull Set<String> dataTableTypes,
                                                          @NotNull Set<String> docStringTypes,
                                                          boolean defaultConverter,
                                                          @NotNull List<Converter> all,
                                                          @NotNull JavaGlueReach stepReach) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        int captures = patternCaptureCount(StepType.Kind.ANY, pattern, patternKind, parameterTypes);
        if (parameters.length == 0 || captures < 0 || parameters.length != captures + 1) {
            return null;
        }
        PsiParameter last = parameters[parameters.length - 1];
        String type = last.getType().getCanonicalText();
        if (DATA_TABLE.equals(type) || DOC_STRING.equals(type) || dataTableTypes.contains(type)
                || docStringTypes.contains(type) || defaultConverter) {
            return null;
        }
        Converter outside = firstConverter(all, converter -> (converter.kind() == ConverterKind.DATA_TABLE_TYPE
                || converter.kind() == ConverterKind.DOC_STRING_TYPE) && converter.returnType().equals(type));
        if (outside == null) {
            return null;
        }
        return new TrailingOutOfCover(last, outside, "its " + last.getName() + " is converted by " + outside.label()
                + ", which " + cannotServe(outside, stepReach));
    }

    /** @return why {@code converter} cannot serve a step of {@code step}'s reach, as a predicate */
    static @NotNull String cannotServe(@NotNull Converter converter, @NotNull JavaGlueReach step) {
        return "is " + converter.reach().describe() + " and cannot serve " + step.describe();
    }

    private static void addFix(Map<PsiClass, IntentionAction> fixes, Converter converter, JavaGlueReach step) {
        PsiClass owner = converter.method().getContainingClass();
        if (owner != null && converter.reach().module() != null && !fixes.containsKey(owner)) {
            fixes.put(owner, JavaGlueVisibilityFix.of(owner, converter.reach().visibilityCovering(step)));
        }
    }

    private static @Nullable Converter firstConverter(List<Converter> all, Predicate<Converter> test) {
        for (Converter converter : all) {
            if (test.test(converter)) {
                return converter;
            }
        }
        return null;
    }

    /**
     * The placeholders of a step expression, each once, in order, read with every parameter type of the project,
     * those not serving the step included, as {@link io.pickleflow.gherkin.model.step.StepMatcher} would read them.
     */
    static @NotNull List<String> placeholders(@NotNull String pattern, @NotNull List<Converter> converters) {
        List<ParameterTypeSchema> known = new ArrayList<>(ParameterTypeSchema.defaults());
        for (Converter converter : converters) {
            if (converter.parameterType() != null) {
                known.add(converter.parameterType());
            }
        }
        Set<String> placeholders = new LinkedHashSet<>();
        for (StepExpressionAnalysis.Highlight highlight : StepExpressionAnalysis.highlights(pattern,
                StepType.PatternKind.EXPRESSION, known)) {
            placeholders.add(pattern.substring(highlight.offset(), highlight.end()));
        }
        return List.copyOf(placeholders);
    }

    /**
     * The DocString content types converted only by glue not reaching the feature, each once.
     */
    private static List<GherkinUnavailableDocStringType> unavailableContentTypes(List<Converter> converters,
                                                                                 Converters forFeature,
                                                                                 @Nullable Module targetModule,
                                                                                 @Nullable String featurePackage) {
        Set<String> reaching = new HashSet<>();
        for (String contentType : forFeature.contentTypes()) {
            reaching.add(contentType.toLowerCase(Locale.ROOT));
        }
        Map<String, GherkinUnavailableDocStringType> unavailable = new LinkedHashMap<>();
        for (Converter converter : converters) {
            if (converter.kind() != ConverterKind.DOC_STRING_TYPE) {
                continue;
            }
            String notReaching = converter.reach().whyNotReaching(targetModule, featurePackage);
            if (notReaching == null) {
                continue;
            }
            for (String contentType : converter.contentTypes()) {
                String key = contentType.toLowerCase(Locale.ROOT);
                if (reaching.contains(key) || unavailable.containsKey(key)) {
                    continue;
                }
                List<IntentionAction> fixes = new ArrayList<>();
                PsiClass owner = converter.method().getContainingClass();
                Glue.Visibility visibility = converter.reach().visibilityReaching(targetModule);
                if (owner != null && converter.reach().module() != null && visibility != null) {
                    fixes.add(JavaGlueVisibilityFix.of(owner, visibility));
                }
                unavailable.put(key, new GherkinUnavailableDocStringType(contentType,
                        new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                                converter.label() + " " + notReaching, fixes)));
            }
        }
        return List.copyOf(unavailable.values());
    }

    /** @return {@code Class.method}, for a person */
    static @NotNull String label(@NotNull PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        String className = owner != null && owner.getName() != null ? owner.getName() : "";
        return className.isEmpty() ? method.getName() : className + "." + method.getName();
    }

    /**
     * @return {@code stepClass} and every annotation type of {@code scope} composed with it, directly or through others
     */
    static Set<PsiClass> discoverStepCarriers(PsiClass stepClass, GlobalSearchScope scope) {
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

    /**
     * The parameter type a {@code @ParameterType}'s attributes declare, or {@code null} while they are incomplete or
     * invalid. An example its regular expressions do not match is left out, so the type still serves its steps; the
     * annotator reports the example.
     */
    static @Nullable ParameterTypeSchema parameterTypeSchema(@NotNull String placeholder,
                                                             @NotNull List<String> regexps,
                                                             @NotNull Map<String, Object> values,
                                                             @NotNull String typeName) {
        int valueGroup = JavaPsiAnnotationHelper.asInt(values.get("valueGroup"), 0);
        String escape = JavaPsiAnnotationHelper.stringOrEmpty(values.get("escape"));
        String description = JavaPsiAnnotationHelper.stringOrEmpty(values.get("description"));
        String example = JavaPsiAnnotationHelper.stringOrEmpty(values.get("example"));
        try {
            return new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, typeName, description, example);
        } catch (IllegalArgumentException invalid) {
            try {
                return example.isEmpty() ? null
                        : new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, typeName, description);
            } catch (IllegalArgumentException incomplete) {
                // ignore incomplete placeholder/regexp while editing Java source
                return null;
            }
        }
    }

    static List<Map<String, Object>> stepBindings(PsiMethod method, JavaPsiAnnotationModel model) {
        List<Map<String, Object>> bindings = new ArrayList<>();
        for (PsiAnnotation ann : method.getAnnotations()) {
            ComposedAnnotations.collectBindings(model, ann, STEP, bindings);
        }
        return bindings;
    }

    /**
     * @return whether glue of {@code owner} applies to a feature of {@code targetModule} in {@code featurePackage}
     */
    static boolean isVisible(@Nullable PsiClass owner,
                             @NotNull JavaPsiFacade facade,
                             @Nullable Module targetModule,
                             @Nullable String featurePackage,
                             @NotNull PsiConstantEvaluationHelper eval) {
        return JavaGlueReach.of(owner, facade, eval).reaches(targetModule, featurePackage);
    }

    private record ArgumentSignature(List<StepType.Parameter> parameters, StepType.Argument argument,
                                     StepType.TableHeader table) {}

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
            return new ArgumentSignature(List.of(), StepType.Argument.NONE, StepType.TableHeader.NONE);
        }
        int patternCaptures = patternCaptureCount(kind, pattern, patternKind, paramTypeList);
        PsiParameter lastParam = params[params.length - 1];
        StepType.Argument argument = StepType.Argument.NONE;
        int captureCount = params.length;
        if (patternCaptures < 0 || params.length == patternCaptures + 1) {
            String lastCanonical = lastParam.getType().getCanonicalText();
            boolean isTableParam = DATA_TABLE.equals(lastCanonical);
            boolean isDocParam = DOC_STRING.equals(lastCanonical);
            boolean transposed = lastParam.hasAnnotation(TRANSPOSE);
            boolean isTableConverter = dataTableReturnTypes.contains(lastCanonical);
            boolean isDocConverter = docStringReturnTypes.contains(lastCanonical);
            StepType.Argument resolved = StepType.Argument.resolve(
                    isTableParam, isDocParam, transposed, isTableConverter, isDocConverter,
                    hasDefaultConverter && patternCaptures >= 0);
            if (resolved == null && transposed && !isDocParam) {
                // Lenient fallback while the user has added @Transpose before adding a @DataTableType converter.
                resolved = StepType.Argument.DATA_TABLE;
            }
            if (resolved != null) {
                argument = resolved;
                captureCount--;
            }
        }
        List<StepType.Parameter> list = new ArrayList<>(captureCount);
        for (int i = 0; i < captureCount; i++) {
            String name = params[i].getName();
            String type = params[i].getType().getPresentableText();
            list.add(StepType.Parameter.of(name, type));
        }
        StepType.TableHeader table = argument == StepType.Argument.DATA_TABLE || argument == StepType.Argument.ANY
                ? tableHeader(lastParam) : StepType.TableHeader.NONE;
        return new ArgumentSignature(List.copyOf(list), argument, table);
    }

    /**
     * The header a table converted into {@code parameter} is expected to have: the components of the record it is,
     * or of the record a {@code List}, {@code Set}, {@code Collection} or {@code Iterable} of it holds, as an object
     * mapper names columns; down the first column when the parameter says {@code @Transpose}.
     */
    static StepType.TableHeader tableHeader(PsiParameter parameter) {
        PsiType type = parameter.getType();
        if (type instanceof PsiClassType classType) {
            PsiClass container = classType.resolve();
            PsiType[] arguments = classType.getParameters();
            // a container not resolved, with no JDK set up say, is known by its simple name
            boolean collection = container != null ? COLLECTIONS.contains(container.getQualifiedName())
                    : COLLECTIONS.stream().anyMatch(name -> name.endsWith("." + classType.getClassName()));
            if (arguments.length == 1 && collection) {
                type = arguments[0];
            }
        }
        PsiClass element = type instanceof PsiClassType classType ? classType.resolve() : null;
        if (element == null || !element.isRecord()) {
            return StepType.TableHeader.NONE;
        }
        List<String> names = new ArrayList<>();
        for (PsiRecordComponent component : element.getRecordComponents()) {
            String name = component.getName();
            if (name == null || name.isBlank()) {
                return StepType.TableHeader.NONE;
            }
            names.add(name);
        }
        return new StepType.TableHeader(names, parameter.hasAnnotation(TRANSPOSE));
    }

    /** The containers a table of records converts into. */
    private static final Set<String> COLLECTIONS = Set.of(List.class.getName(), Set.class.getName(),
            Collection.class.getName(), Iterable.class.getName());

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

    static StepType.PatternKind parsePatternKind(@Nullable Object value) {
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

    /**
     * Orders methods deterministically, overloads included, so a rescan gives every method the same step id.
     */
    private static String methodKey(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        String ownerName = owner != null ? JavaPsiAnnotationModel.classId(owner) : "";
        StringBuilder key = new StringBuilder(ownerName)
                .append('#').append(method.getName()).append('(');
        PsiParameter[] parameters = method.getParameterList().getParameters();
        for (int i = 0; i < parameters.length; i++) {
            key.append(i == 0 ? "" : ",").append(parameters[i].getType().getCanonicalText());
        }
        return key.append(')').toString();
    }

    private static String stepWhere(PsiMethod method,
                                    @Nullable PsiClass owner,
                                    JavaPsiFacade facade,
                                    JavaPsiAnnotationModel model,
                                    PsiConstantEvaluationHelper eval,
                                    Map<String, TagType> tagTypesById) {
        List<String> parts = new ArrayList<>();
        collectFilterConditions(method.getAnnotations(), model, eval, tagTypesById, parts);
        for (PsiClass current = owner; current != null; current = current.getContainingClass()) {
            collectFilterConditions(current.getAnnotations(), model, eval, tagTypesById, parts);
        }
        if (owner != null) {
            PsiModifierList pkgMods = packageAnnotations(owner, facade);
            if (pkgMods != null) {
                collectFilterConditions(pkgMods.getAnnotations(), model, eval, tagTypesById, parts);
            }
        }
        return QueryText.andAll(parts);
    }

    private static @Nullable PsiModifierList packageAnnotations(@NotNull PsiClass owner,
                                                              @NotNull JavaPsiFacade facade) {
        PsiFile file = owner.getContainingFile();
        PsiDirectory dir = file != null ? file.getContainingDirectory() : null;
        if (dir != null && dir.findFile("package-info.java") instanceof PsiJavaFile pkgFile) {
            PsiPackageStatement stmt = pkgFile.getPackageStatement();
            if (stmt != null) {
                return stmt.getAnnotationList();
            }
        }
        if (file instanceof PsiClassOwner classOwner) {
            String pkgName = classOwner.getPackageName();
            if (!pkgName.isEmpty()) {
                PsiPackage pkg = facade.findPackage(pkgName);
                if (pkg != null) {
                    return pkg.getAnnotationList();
                }
            }
        }
        return null;
    }

    private static void collectFilterConditions(PsiAnnotation[] annotations,
                                                JavaPsiAnnotationModel model,
                                                PsiConstantEvaluationHelper eval,
                                                Map<String, TagType> tagTypesById,
                                                List<String> parts) {
        for (PsiAnnotation ann : annotations) {
            List<PsiAnnotation> whereAnns = new ArrayList<>();
            ComposedAnnotations.collectTargetAnnotations(model, ann, WHERE, whereAnns);
            for (PsiAnnotation whereAnn : whereAnns) {
                Object val = JavaPsiAnnotationHelper.evaluate(whereAnn.findAttributeValue("value"), eval);
                if (val instanceof String query) {
                    String parenthesized = QueryText.parenthesize(query);
                    if (!parenthesized.isEmpty()) {
                        parts.add(parenthesized);
                    }
                }
            }
            PsiClass type = ann.resolveAnnotationType();
            if (type == null || WHERE.equals(type.getQualifiedName())) {
                continue;
            }
            TagType tagType = tagTypesById.get(JavaPsiAnnotationModel.classId(type));
            if (tagType == null) {
                continue;
            }
            Map<String, Object> explicitRaw = JavaPsiAnnotationHelper.explicitValues(ann, eval);
            Map<String, PsiType> attrTypes = JavaPsiAnnotationHelper.annotationAttributeTypes(type);
            Map<String, Object> explicit = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : explicitRaw.entrySet()) {
                TagAttribute attr = tagType.attribute(entry.getKey()).orElse(null);
                if (attr == null) {
                    continue;
                }
                Object plain = JavaPsiAnnotationHelper.plainValue(entry.getValue(), attrTypes.get(entry.getKey()), eval);
                if (plain != null) {
                    explicit.put(attr.name(), plain);
                }
            }
            parts.add(QueryText.tagQuery(tagType, explicit));
        }
    }
}
