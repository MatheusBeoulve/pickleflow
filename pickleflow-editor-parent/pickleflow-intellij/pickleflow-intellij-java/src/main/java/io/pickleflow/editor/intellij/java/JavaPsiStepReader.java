package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiRecordComponent;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableStep;
import io.pickleflow.editor.intellij.java.JavaPsiConverterReader.ArgumentConverters;
import io.pickleflow.editor.intellij.java.JavaPsiConverterReader.Converter;
import io.pickleflow.editor.intellij.java.JavaPsiConverterReader.ConverterKind;
import io.pickleflow.editor.intellij.java.JavaPsiConverterReader.Converters;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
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
import org.jetbrains.annotations.TestOnly;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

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

    /**
     * @param targets               the method of each step, by its {@code StepType.id()}: an unavailable one's too,
     *                              so that a step it would match still leads to it
     * @param parameterTypeTargets  for each available step, by its {@code StepType.id()}, the methods declaring the
     *                              parameter types that serve it, by placeholder; built-in types have none
     * @param argumentTargets       for each available step taking a table or DocString, by its {@code StepType.id()},
     *                              what converts it
     */
    record Result(
            @NotNull List<StepType> stepTypes,
            @NotNull Collection<ParameterTypeSchema> parameterTypes,
            @NotNull List<String> docStringTypes,
            @NotNull Map<String, PsiMethod> targets,
            @NotNull Map<String, Map<String, PsiMethod>> parameterTypeTargets,
            @NotNull Map<String, ArgumentConverters<PsiMethod>> argumentTargets,
            @NotNull List<GherkinUnavailableStep> unavailableSteps,
            @NotNull List<GherkinUnavailableDocStringType> unavailableDocStringTypes) {}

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
     * A step definition as a build module's glue reads it, whichever feature it is for.
     *
     * @param serving the converters that serve it, as its reach lets them
     */
    record ModuleStep(@NotNull StepType stepType,
                      @NotNull PsiMethod method,
                      @Nullable PsiClass owner,
                      @NotNull JavaGlueReach reach,
                      @NotNull List<ParameterTypeSchema> parameterTypes,
                      @Nullable String broken,
                      @NotNull List<IntentionAction> fixes,
                      @NotNull Converters serving) {}

    /**
     * The step definitions and converters a build module's glue holds: what every feature of the module is read
     * against, each feature's package then deciding what reaches it (see {@link #forFeature}).
     */
    record ModuleGlue(@NotNull List<Converter> converters, @NotNull List<ModuleStep> steps) {}

    private static final AtomicLong MODULE_READS = new AtomicLong();

    /** @return how many times a module's glue has been read, for tests to tell a read from a cached one */
    @TestOnly
    static long moduleReads() {
        return MODULE_READS.get();
    }

    /**
     * Reads the step definitions and converters {@code scope} holds, in declaration order: the search and binding
     * work, done once for all of a module's features.
     */
    static @NotNull ModuleGlue readModule(@NotNull Project project,
                                          @NotNull GlobalSearchScope scope,
                                          @NotNull List<TagType> tagTypes) {
        MODULE_READS.incrementAndGet();
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        JavaPsiAnnotationModel model = new JavaPsiAnnotationModel(eval);
        Map<String, TagType> tagTypesById = new HashMap<>(tagTypes.size());
        for (TagType tagType : tagTypes) {
            tagTypesById.put(tagType.id(), tagType);
        }
        List<Converter> converters = JavaPsiConverterReader.readConverters(facade, scope, eval);

        PsiClass stepAnnClass = facade.findClass(STEP, scope);
        if (stepAnnClass == null) {
            return new ModuleGlue(converters, List.of());
        }
        // Discover @Step plus @Given, @When, @Then, @Step.List, and user annotations meta-annotated with @Step.
        Set<PsiMethod> candidateMethods = new HashSet<>();
        for (PsiClass carrier : JavaGlueMethods.discoverCarriers(stepAnnClass, scope)) {
            candidateMethods.addAll(AnnotatedElementsSearch.searchPsiMethods(carrier, scope).findAll());
        }
        PsiClass stepListClass = facade.findClass(STEP_LIST, scope);
        if (stepListClass != null) {
            candidateMethods.addAll(AnnotatedElementsSearch.searchPsiMethods(stepListClass, scope).findAll());
        }
        List<PsiMethod> sortedMethods = new ArrayList<>(candidateMethods);
        sortedMethods.sort(Comparator.comparing(JavaGlueMethods::methodKey));

        List<ModuleStep> steps = new ArrayList<>();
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
                String id = JavaGlueMethods.uniqueId(ownerName, method.getName(), seenIds);
                String where = JavaGlueMethods.whereOf(method, owner, facade, model, eval, tagTypesById);
                StepType stepType;
                try {
                    stepType = new StepType(id, kind, pattern, patternKind, signature.parameters(),
                            signature.argument(), description, deprecated, where, signature.table());
                } catch (IllegalArgumentException ignored) {
                    // ignore incomplete/invalid step regex or expression while user edits Java source
                    continue;
                }
                steps.add(new ModuleStep(stepType, method, owner, stepReach, bound.parameterTypes(), bound.broken(),
                        bound.fixes(), serving));
            }
        }
        return new ModuleGlue(converters, List.copyOf(steps));
    }

    /**
     * What a feature of {@code targetModule} in {@code featurePackage} can use of a module's glue, closest glue first,
     * and what exists but it cannot use, with why: cheap, as the module's glue is read already.
     */
    static @NotNull Result forFeature(@NotNull ModuleGlue glue,
                                      @Nullable Module targetModule,
                                      @Nullable String featurePackage) {
        Converters forFeature = Converters.of(glue.converters(),
                converter -> converter.reach().reaches(targetModule, featurePackage));
        List<GherkinUnavailableDocStringType> unavailableDocStringTypes =
                JavaPsiConverterReader.unavailableContentTypes(glue.converters(), forFeature, targetModule, featurePackage);

        record Available(StepType stepType, int closeness) {}

        List<Available> available = new ArrayList<>();
        List<GherkinUnavailableStep> unavailable = new ArrayList<>();
        Map<String, PsiMethod> targets = new LinkedHashMap<>();
        Map<String, Map<String, PsiMethod>> parameterTypeTargets = new HashMap<>();
        Map<String, ArgumentConverters<PsiMethod>> argumentTargets = new HashMap<>();
        for (ModuleStep step : glue.steps()) {
            StepType stepType = step.stepType();
            String id = stepType.id();
            PsiMethod method = step.method();
            targets.put(id, method);
            String notReaching = step.reach().whyNotReaching(targetModule, featurePackage);
            if (notReaching != null) {
                List<IntentionAction> fixes = new ArrayList<>();
                Glue.Visibility reaching = step.reach().visibilityReaching(targetModule);
                if (step.owner() != null && step.reach().module() != null && reaching != null) {
                    fixes.add(JavaGlueVisibilityFix.of(step.owner(), reaching));
                }
                unavailable.add(new GherkinUnavailableStep(stepType, step.parameterTypes(),
                        new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                                JavaGlueMethods.label(method) + " " + notReaching, fixes)));
            } else if (step.broken() != null) {
                unavailable.add(new GherkinUnavailableStep(stepType, step.parameterTypes(),
                        new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.BROKEN, step.broken(),
                                step.fixes())));
            } else {
                available.add(new Available(stepType, step.reach().closeness()));
                parameterTypeTargets.put(id, step.serving().parameterTypeMethods());
                if (stepType.argument() != StepType.Argument.NONE) {
                    PsiParameter[] parameters = method.getParameterList().getParameters();
                    argumentTargets.put(id, step.serving().argument(
                            parameters[parameters.length - 1].getType().getCanonicalText()));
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
                Map.copyOf(parameterTypeTargets),
                Map.copyOf(argumentTargets),
                List.copyOf(unavailable),
                unavailableDocStringTypes);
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
                Converter outside = JavaPsiConverterReader.firstConverter(all,
                        converter -> converter.kind() == ConverterKind.PARAMETER_TYPE
                                && Objects.requireNonNull(converter.parameterType()).placeholder().equals(placeholder));
                if (outside == null) {
                    // no such parameter type at all: the pattern is wrong, which the Java editor reports
                    continue;
                }
                parameterTypes.put(placeholder, outside.parameterType());
                problems.add(placeholder + " is converted by " + outside.label() + ", which "
                        + JavaPsiConverterReader.cannotServe(outside, stepReach));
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
                : JavaGlueMethods.label(method) + ": " + String.join("; ", problems);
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
        Converter outside = JavaPsiConverterReader.firstConverter(all,
                converter -> (converter.kind() == ConverterKind.DATA_TABLE_TYPE
                        || converter.kind() == ConverterKind.DOC_STRING_TYPE) && converter.returnType().equals(type));
        if (outside == null) {
            return null;
        }
        return new TrailingOutOfCover(last, outside, "its " + last.getName() + " is converted by " + outside.label()
                + ", which " + JavaPsiConverterReader.cannotServe(outside, stepReach));
    }

    private static void addFix(Map<PsiClass, IntentionAction> fixes, Converter converter, JavaGlueReach step) {
        PsiClass owner = converter.method().getContainingClass();
        if (owner != null && converter.reach().module() != null && !fixes.containsKey(owner)) {
            fixes.put(owner, JavaGlueVisibilityFix.of(owner, converter.reach().visibilityCovering(step)));
        }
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

}
