package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.GlueProblem;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.glue.rules.GlueExports;
import io.github.pickleflow.glue.rules.GlueQueries;
import io.github.pickleflow.glue.rules.GlueReader;
import io.github.pickleflow.glue.rules.Reaches;
import io.github.pickleflow.intellij.gherkin.api.GherkinConfigurer;
import io.github.pickleflow.intellij.gherkin.api.GherkinGlueUnavailability;
import io.github.pickleflow.intellij.gherkin.api.GherkinHook;
import io.github.pickleflow.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.github.pickleflow.intellij.gherkin.api.GherkinUnavailableStep;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * A build module's glue as the editor reads it: through the shared JVM glue rules ({@link GlueReader}) over IntelliJ
 * PSI ({@link PsiGlueBackend}), so features see the glue the indexer binds them to, in whatever JVM language it is
 * written, Cucumber's included. Read once; each feature package then takes what reaches it ({@link #forFeature}),
 * with why the rest does not, for a person.
 */
final class PsiModuleGlue {

    private static final AtomicLong READS = new AtomicLong();

    private final PsiGlueBackend backend;
    private final io.github.pickleflow.glue.model.api.Glue<PsiClass, PsiMethod> glue;
    private final @Nullable Module module;
    private final @Nullable String buildModule;

    /**
     * What converts a step's trailing table or DocString.
     *
     * @param <M>        what stands for a converter method, such as the method or a pointer to it
     * @param dataTable  what converts its table, or {@code null}, such as when it takes the table as it is
     * @param docStrings what converts its DocStrings, by content type in lower case ({@code ""} for none)
     * @param fallback   what converts a table or DocString nothing above does, the default converter, or {@code null}
     */
    record ArgumentConverters<M>(@Nullable M dataTable,
                                 Map<String, M> docStrings,
                                 @Nullable M fallback) {

        /**
         * @param contentType a DocString's content type, as written, {@code ""} for none
         * @return what converts a DocString of {@code contentType}, or {@code null}
         */
        @Nullable M docString(String contentType) {
            M converter = docStrings.get(contentType.strip().toLowerCase(Locale.ROOT));
            return converter != null ? converter : fallback;
        }

        /** @return what converts a table, or {@code null} */
        @Nullable M table() {
            return dataTable != null ? dataTable : fallback;
        }

        /** @return the same converters, each as {@code mapping} gives it */
        <R> ArgumentConverters<R> map(Function<? super M, ? extends R> mapping) {
            Map<String, R> mapped = new HashMap<>(docStrings.size());
            docStrings.forEach((contentType, converter) -> mapped.put(contentType, mapping.apply(converter)));
            return new ArgumentConverters<R>(dataTable != null ? mapping.apply(dataTable) : null, Map.copyOf(mapped),
                    fallback != null ? mapping.apply(fallback) : null);
        }
    }

    /**
     * What reaches a feature of the module in one package, and what exists but does not, with why.
     *
     * @param stepTypes                 its step definitions, closest glue first
     * @param parameterTypes            the parameter types its steps are read with
     * @param docStringTypes            the DocString content types converted for it
     * @param targets                   the method of each step, an unavailable one's too, by its id
     * @param parameterTypeTargets      for each available step, the methods declaring the parameter types it is read
     *                                  with, by placeholder; built-in types have none
     * @param argumentTargets           for each available step taking a table or DocString, what converts it
     * @param unavailableSteps          the step definitions that exist but cannot be used by it, with why
     * @param unavailableDocStringTypes the content types converted only by glue not reaching it, with why
     * @param hooks                     the hooks wrapping its nodes
     * @param hookTargets               the method of each hook, by its id
     */
    record FeatureGlue(List<StepType> stepTypes,
                       List<ParameterTypeSchema> parameterTypes,
                       List<String> docStringTypes,
                       Map<String, PsiMethod> targets,
                       Map<String, Map<String, PsiMethod>> parameterTypeTargets,
                       Map<String, ArgumentConverters<PsiMethod>> argumentTargets,
                       List<GherkinUnavailableStep> unavailableSteps,
                       List<GherkinUnavailableDocStringType> unavailableDocStringTypes,
                       List<GherkinHook> hooks,
                       Map<String, PsiMethod> hookTargets) {}

    /**
     * @param project the project
     * @param scope   the module's classes with its dependencies' and libraries', or the project's
     * @param module  the module, or {@code null} when reading for features in none
     */
    PsiModuleGlue(Project project, GlobalSearchScope scope, @Nullable Module module) {
        READS.incrementAndGet();
        this.backend = new PsiGlueBackend(project, scope, module);
        this.glue = new GlueReader<PsiClass, PsiMethod, PsiAnnotation>(backend, GlueDialects.all()).read();
        this.module = module;
        this.buildModule = module == null ? null : PsiGlueBackend.buildModuleName(module);
    }

    /** @return how many times a module's glue has been read, for tests to tell a read from a cached one */
    @TestOnly
    static long reads() {
        return READS.get();
    }

    /** @return the glue as read */
    io.github.pickleflow.glue.model.api.Glue<PsiClass, PsiMethod> glue() {
        return glue;
    }

    /**
     * Whether two elements are one declaration: equivalent, or written as one, such as two light methods the IDE
     * makes of one Kotlin function, which it may make anew each time it is asked.
     */
    private static boolean sameDeclaration(PsiElement read, PsiElement asked) {
        if (read.isEquivalentTo(asked)) {
            return true;
        }
        PsiElement readSource = read.getNavigationElement();
        PsiElement askedSource = asked.getNavigationElement();
        return readSource != null && askedSource != null
                && read.getManager().areElementsEquivalent(readSource, askedSource);
    }

    /**
     * @param owner a class
     * @return the reach of what it declares, as the rules decide it, whether it declares glue or not
     */
    Reach reach(PsiClass owner) {
        return Reaches.of(backend, owner);
    }

    /**
     * @param owner a class
     * @return its reach as the editor words it
     */
    JavaGlueReach presentedReach(PsiClass owner) {
        return presented(reach(owner), owner);
    }

    /**
     * @param method a method
     * @return what the rules find wrong with it
     */
    List<GlueProblem<PsiClass, PsiMethod>> problems(PsiMethod method) {
        List<GlueProblem<PsiClass, PsiMethod>> found = new ArrayList<>();
        for (GlueProblem<PsiClass, PsiMethod> problem : glue.problems()) {
            if (problem.method() != null && sameDeclaration(problem.method(), method)) {
                found.add(problem);
            }
        }
        return found;
    }

    /**
     * @param owner a class
     * @return what the rules find wrong with it, not with one of its methods
     */
    List<GlueProblem<PsiClass, PsiMethod>> problems(PsiClass owner) {
        List<GlueProblem<PsiClass, PsiMethod>> found = new ArrayList<>();
        for (GlueProblem<PsiClass, PsiMethod> problem : glue.problems()) {
            if (problem.method() == null && problem.owner() != null && sameDeclaration(problem.owner(), owner)) {
                found.add(problem);
            }
        }
        return found;
    }

    /**
     * @param method a method
     * @return its step definitions, those the rules refused for converters that cannot serve them included
     */
    List<GlueStep<PsiClass, PsiMethod>> steps(PsiMethod method) {
        List<GlueStep<PsiClass, PsiMethod>> found = new ArrayList<>();
        for (GlueStep<PsiClass, PsiMethod> step : glue.steps()) {
            if (sameDeclaration(step.method(), method)) {
                found.add(step);
            }
        }
        found.addAll(brokenSteps(method));
        return found;
    }

    /**
     * @param type a class
     * @return the tag it declares, as the rules read it, or {@code null} when it is no {@code @Meta} tag type
     */
    @Nullable TagDeclaration<PsiClass> tag(PsiClass type) {
        for (TagDeclaration<PsiClass> tag : glue.tags()) {
            if (sameDeclaration(tag.declaration(), type)) {
                return tag;
            }
        }
        return null;
    }

    /**
     * @param reach          a piece of glue's reach
     * @param featurePackage a feature's package, empty for none
     * @return whether it reaches a feature of this module in that package
     */
    boolean reaches(Reach reach, String featurePackage) {
        return Reaches.reaches(reach, buildModule, featurePackage);
    }

    /**
     * @param method a method
     * @return its step definitions the rules refused for converters that cannot serve them
     */
    List<GlueStep<PsiClass, PsiMethod>> brokenSteps(PsiMethod method) {
        List<GlueStep<PsiClass, PsiMethod>> found = new ArrayList<>();
        for (GlueStep<PsiClass, PsiMethod> step : glue.brokenSteps()) {
            if (sameDeclaration(step.method(), method)) {
                found.add(step);
            }
        }
        return found;
    }

    /**
     * @param method a method
     * @return the converter the rules read it as, or {@code null} when they refused it or it is none
     */
    @Nullable Converter<PsiClass, PsiMethod> converter(PsiMethod method) {
        for (Converter<PsiClass, PsiMethod> converter : glue.converters()) {
            if (sameDeclaration(converter.method(), method)) {
                return converter;
            }
        }
        return null;
    }

    /**
     * A converter a step is bound to that cannot serve it, for its reach is narrower than the step's.
     *
     * @param placeholder the placeholder it converts, or {@code null} when it converts the trailing table or DocString
     * @param converter   the converter
     * @param reason      why it cannot serve the step, for a person: {@code "{p} is converted by …"} or
     *                    {@code "its <parameter> is converted by …"}
     * @param fix         the edit letting it serve the step, or {@code null} when it is not in the project's sources
     */
    record OutOfCover(@Nullable String placeholder, Converter<PsiClass, PsiMethod> converter, String reason,
                      @Nullable IntentionAction fix) {}

    /**
     * @param step a step definition the rules refused for its converters ({@link #brokenSteps})
     * @return each converter it is bound to that cannot serve it, its placeholders' first, then its trailing
     *         argument's
     */
    List<OutOfCover> outOfCover(GlueStep<PsiClass, PsiMethod> step) {
        JavaGlueReach stepReach = presented(step.reach(), step.owner());
        List<OutOfCover> found = new ArrayList<>();
        for (Conversion<PsiClass, PsiMethod> conversion : step.conversions()) {
            if (conversion instanceof Conversion.Converted<PsiClass, PsiMethod> converted
                    && converted.converter().parameterType() != null
                    && !Reaches.covers(converted.converter().reach(), step.reach())) {
                String placeholder = converted.converter().parameterType().placeholder();
                found.add(new OutOfCover(placeholder, converted.converter(),
                        placeholder + " is converted by " + cannotServe(converted.converter(), stepReach),
                        fix(converted.converter(), stepReach)));
            }
        }
        Set<Converter<PsiClass, PsiMethod>> trailing = new LinkedHashSet<>();
        if (step.table() != null) {
            addIfPresent(trailing, step.table().converter());
            addIfPresent(trailing, step.table().defaultConverter());
        }
        if (step.docString() != null) {
            trailing.addAll(step.docString().converters());
            addIfPresent(trailing, step.docString().defaultConverter());
        }
        String parameter = lastParameterName(step.method());
        for (Converter<PsiClass, PsiMethod> converter : trailing) {
            if (!Reaches.covers(converter.reach(), step.reach())) {
                found.add(new OutOfCover(null, converter,
                        "its " + parameter + " is converted by " + cannotServe(converter, stepReach),
                        fix(converter, stepReach)));
            }
        }
        return found;
    }

    /**
     * @param converter a converter
     * @param step      the reach of a step it cannot serve
     * @return why, for a person: {@code "Class.method, which is … and cannot serve …"}
     */
    String cannotServe(Converter<PsiClass, PsiMethod> converter, JavaGlueReach step) {
        return JavaGlueMethods.label(converter.method()) + ", which is "
                + presented(converter.reach(), converter.owner()).describe() + " and cannot serve " + step.describe();
    }

    /**
     * @param converter a converter
     * @param step      the reach of a step it cannot serve
     * @return the edit widening it to serve the step, or {@code null} when it is not in the project's sources
     */
    @Nullable IntentionAction fix(Converter<PsiClass, PsiMethod> converter, JavaGlueReach step) {
        JavaGlueReach reach = presented(converter.reach(), converter.owner());
        return reach.module() == null ? null
                : JavaGlueVisibilityFix.of(converter.owner(), reach.visibilityCovering(step));
    }

    /** @return the tag types, each with its {@code @Meta} type */
    Map<TagType, PsiClass> tagTypes() {
        Map<TagType, PsiClass> tags = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>();
        for (TagDeclaration<PsiClass> tag : glue.tags()) {
            if (ids.add(tag.type().id())) {
                tags.put(tag.type(), tag.declaration());
            }
        }
        return tags;
    }

    /**
     * The configurers, as a run lists them: those bound by a tag, by their tag type, then those bound by a query. A
     * run applies each wherever it binds: none is narrowed to what reaches a feature.
     *
     * @return each with its class
     */
    Map<GherkinConfigurer, PsiClass> configurers() {
        Map<GherkinConfigurer, PsiClass> configurers = new LinkedHashMap<>();
        Set<String> ids = new HashSet<>();
        for (TagDeclaration<PsiClass> tag : glue.tags()) {
            for (Configurer<PsiClass> configurer : tag.configurers()) {
                add(configurers, ids, tag.type().id(), backend.binaryName(tag.declaration()), configurer);
            }
        }
        for (Configurer<PsiClass> configurer : glue.configurers()) {
            PsiClass subject = configurer.subject();
            add(configurers, ids, null, subject != null ? backend.binaryName(subject)
                    : "where " + GlueExports.where(configurer.filter()), configurer);
        }
        return configurers;
    }

    private void add(Map<GherkinConfigurer, PsiClass> configurers, Set<String> ids, @Nullable String tagTypeId,
                     String holder, Configurer<PsiClass> configurer) {
        PsiClass implementation = configurer.implementation();
        String id = JavaGlueMethods.uniqueId(holder, backend.binaryName(implementation), ids);
        configurers.put(new GherkinConfigurer(id, tagTypeId, configurer.order(),
                GlueExports.where(configurer.filter()), backend.simpleName(implementation)), implementation);
    }

    /**
     * @param featurePackage a feature's package, empty for none
     * @param elsewhere      the glue of the other build modules the feature's module depends on, whose glue only
     *                       reaches it when it is library glue: what of it does not is listed as out of reach
     * @return what of the glue reaches a feature of this module in {@code featurePackage}, and what does not
     */
    FeatureGlue forFeature(String featurePackage, List<PsiModuleGlue> elsewhere) {
        record Available(StepType stepType, int closeness) {}

        List<Available> available = new ArrayList<>();
        List<GherkinUnavailableStep> unavailable = new ArrayList<>();
        Map<String, PsiMethod> targets = new LinkedHashMap<>();
        Map<String, Map<String, PsiMethod>> parameterTypeTargets = new HashMap<>();
        Map<String, ArgumentConverters<PsiMethod>> argumentTargets = new HashMap<>();
        for (GlueStep<PsiClass, PsiMethod> step : glue.steps()) {
            String id = step.stepType().id();
            targets.putIfAbsent(id, step.method());
            if (Reaches.reaches(step.reach(), buildModule, featurePackage)) {
                available.add(new Available(step.stepType(), closeness(step.reach().visibility())));
                parameterTypeTargets.put(id, parameterTypeMethods(step));
                if (step.table() != null || step.docString() != null) {
                    argumentTargets.put(id, argumentConverters(step));
                }
            } else {
                unavailable.add(outOfReach(step, featurePackage));
            }
        }
        for (GlueStep<PsiClass, PsiMethod> step : glue.brokenSteps()) {
            targets.putIfAbsent(step.stepType().id(), step.method());
            unavailable.add(Reaches.reaches(step.reach(), buildModule, featurePackage)
                    ? broken(step)
                    : outOfReach(step, featurePackage));
        }
        for (PsiModuleGlue other : elsewhere) {
            for (GlueStep<PsiClass, PsiMethod> step : other.glue.steps()) {
                if (step.reach().visibility() != Visibility.LIBRARY
                        && other.buildModule != null && other.buildModule.equals(step.reach().module())
                        && targets.putIfAbsent(step.stepType().id(), step.method()) == null) {
                    unavailable.add(outOfReach(step, featurePackage));
                }
            }
        }
        // closest glue first: package glue, then project glue, then library glue, each as read
        available.sort(Comparator.comparingInt(Available::closeness));

        List<GherkinHook> hooks = new ArrayList<>();
        Map<String, PsiMethod> hookTargets = new HashMap<>();
        Set<String> hookIds = new HashSet<>();
        for (Hook<PsiClass, PsiMethod> hook : glue.hooks()) {
            GherkinHook.Wraps wraps = JavaPsiHookReader.wraps(hook.scope());
            if (wraps == null || !Reaches.reaches(hook.reach(), buildModule, featurePackage)) {
                continue;
            }
            String id = JavaGlueMethods.uniqueId(backend.binaryName(hook.owner()), hook.method().getName(), hookIds);
            hooks.add(new GherkinHook(id, wraps, hook.order(), GlueExports.where(hook.filter()),
                    JavaGlueMethods.label(hook.method())));
            hookTargets.put(id, hook.method());
        }

        return new FeatureGlue(
                available.stream().map(Available::stepType).toList(),
                GlueQueries.parameterTypes(glue, buildModule, featurePackage),
                GlueQueries.docStringTypes(glue, buildModule, featurePackage),
                Map.copyOf(targets),
                Map.copyOf(parameterTypeTargets),
                Map.copyOf(argumentTargets),
                List.copyOf(unavailable),
                unavailableContentTypes(featurePackage),
                List.copyOf(hooks),
                Map.copyOf(hookTargets));
    }

    private static int closeness(Visibility visibility) {
        return switch (visibility) {
            case PACKAGE -> 0;
            case PROJECT -> 1;
            case LIBRARY -> 2;
        };
    }

    /** The methods declaring the parameter types a step is read with, by placeholder. */
    private static Map<String, PsiMethod> parameterTypeMethods(GlueStep<PsiClass, PsiMethod> step) {
        Map<String, PsiMethod> methods = new HashMap<>();
        for (Conversion<PsiClass, PsiMethod> conversion : step.conversions()) {
            if (conversion instanceof Conversion.Converted<PsiClass, PsiMethod> converted) {
                ParameterTypeSchema schema = converted.converter().parameterType();
                if (schema != null) {
                    methods.putIfAbsent(schema.placeholder(), converted.converter().method());
                }
            }
        }
        return Map.copyOf(methods);
    }

    /** What converts a step's trailing table or DocString. */
    private static ArgumentConverters<PsiMethod> argumentConverters(GlueStep<PsiClass, PsiMethod> step) {
        TableConversion<PsiClass, PsiMethod> table = step.table();
        DocConversion<PsiClass, PsiMethod> docString = step.docString();
        PsiMethod tableMethod = table != null && table.converter() != null ? table.converter().method() : null;
        Map<String, PsiMethod> docStrings = new HashMap<>();
        Converter<PsiClass, PsiMethod> fallback = table != null ? table.defaultConverter() : null;
        if (docString != null) {
            for (Converter<PsiClass, PsiMethod> converter : docString.converters()) {
                List<String> contentTypes = converter.contentTypes().isEmpty()
                        ? List.of("")
                        : converter.contentTypes();
                for (String contentType : contentTypes) {
                    docStrings.putIfAbsent(contentType.toLowerCase(Locale.ROOT), converter.method());
                }
            }
            if (fallback == null) {
                fallback = docString.defaultConverter();
            }
        }
        return new ArgumentConverters<PsiMethod>(tableMethod, Map.copyOf(docStrings),
                fallback != null ? fallback.method() : null);
    }

    /** The parameter types a step is read with: the built-in ones and those of its own conversions. */
    private static List<ParameterTypeSchema> parameterTypes(GlueStep<PsiClass, PsiMethod> step) {
        Map<String, ParameterTypeSchema> types = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            types.put(builtIn.placeholder(), builtIn);
        }
        for (Converter<PsiClass, PsiMethod> converter : GlueQueries.converters(step)) {
            ParameterTypeSchema schema = converter.parameterType();
            if (schema != null) {
                types.put(schema.placeholder(), schema);
            }
        }
        return List.copyOf(types.values());
    }

    private GherkinUnavailableStep outOfReach(GlueStep<PsiClass, PsiMethod> step, String featurePackage) {
        JavaGlueReach reach = presented(step.reach(), step.owner());
        String why = reach.whyNotReaching(module, featurePackage);
        List<IntentionAction> fixes = new ArrayList<>();
        if (reach.module() != null) {
            fixes.add(JavaGlueVisibilityFix.of(step.owner(), reach.visibilityReaching(module)));
        }
        return new GherkinUnavailableStep(step.stepType(), parameterTypes(step),
                new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                        JavaGlueMethods.label(step.method()) + " " + (why != null ? why : "does not reach it"),
                        fixes));
    }

    /**
     * A step refused for its converters: each it is bound to that cannot serve it, for its reach is narrower than
     * the step's, with the edits that would let it.
     */
    private GherkinUnavailableStep broken(GlueStep<PsiClass, PsiMethod> step) {
        List<String> problems = new ArrayList<>();
        Map<PsiClass, IntentionAction> fixes = new LinkedHashMap<>();
        for (OutOfCover outOfCover : outOfCover(step)) {
            problems.add(outOfCover.reason());
            if (outOfCover.fix() != null) {
                fixes.putIfAbsent(outOfCover.converter().owner(), outOfCover.fix());
            }
        }
        return new GherkinUnavailableStep(step.stepType(), parameterTypes(step),
                new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.BROKEN,
                        JavaGlueMethods.label(step.method()) + ": " + String.join("; ", problems),
                        List.copyOf(fixes.values())));
    }

    private static void addIfPresent(Set<Converter<PsiClass, PsiMethod>> converters,
                                     @Nullable Converter<PsiClass, PsiMethod> converter) {
        if (converter != null) {
            converters.add(converter);
        }
    }

    private static String lastParameterName(PsiMethod method) {
        var parameters = method.getParameterList().getParameters();
        return parameters.length == 0 ? "argument" : parameters[parameters.length - 1].getName();
    }

    /** The DocString content types converted only by glue not reaching the feature, each once. */
    private List<GherkinUnavailableDocStringType> unavailableContentTypes(String featurePackage) {
        Set<String> reaching = new HashSet<>();
        for (String contentType : GlueQueries.docStringTypes(glue, buildModule, featurePackage)) {
            reaching.add(contentType.toLowerCase(Locale.ROOT));
        }
        Map<String, GherkinUnavailableDocStringType> unavailable = new LinkedHashMap<>();
        for (Converter<PsiClass, PsiMethod> converter : glue.converters()) {
            if (converter.kind() != ConverterKind.DOC_STRING_TYPE
                    || Reaches.reaches(converter.reach(), buildModule, featurePackage)) {
                continue;
            }
            JavaGlueReach reach = presented(converter.reach(), converter.owner());
            String why = reach.whyNotReaching(module, featurePackage);
            for (String contentType : converter.contentTypes()) {
                String key = contentType.toLowerCase(Locale.ROOT);
                if (reaching.contains(key) || unavailable.containsKey(key)) {
                    continue;
                }
                List<IntentionAction> fixes = new ArrayList<>();
                if (reach.module() != null) {
                    fixes.add(JavaGlueVisibilityFix.of(converter.owner(), reach.visibilityReaching(module)));
                }
                unavailable.put(key, new GherkinUnavailableDocStringType(contentType,
                        new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                                JavaGlueMethods.label(converter.method()) + " "
                                        + (why != null ? why : "does not reach it"), fixes)));
            }
        }
        return List.copyOf(unavailable.values());
    }

    /** A reach the rules decided, as the editor words it: with the IntelliJ module its glue is in. */
    static JavaGlueReach presented(Reach reach, PsiClass owner) {
        PsiElement source = owner.getNavigationElement();
        Module module = reach.module() == null ? null
                : ModuleUtilCore.findModuleForPsiElement(source != null ? source : owner);
        return new JavaGlueReach(Glue.Visibility.valueOf(reach.visibility().name()), reach.packageName(), module);
    }
}
