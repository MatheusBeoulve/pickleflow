package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import io.avaje.spi.ServiceProvider;
import io.pickleflow.gherkin.jvm.ClasspathDialects;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.GherkinException;
import io.pickleflow.gherkin.model.SourceLocation;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.parser.GherkinParser;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.pickleflow.interchange.bindings.Bindings;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.StepAction;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import io.pickleflow.processor.FeatureFiles.FeatureFile;
import io.pickleflow.processor.GlueReader.GlueStep;
import io.pickleflow.processor.api.GlueSource;
import io.pickleflow.runtime.binding.BuildProblem;
import io.pickleflow.runtime.binding.FeaturePaths;
import io.pickleflow.runtime.binding.JvmProblem;
import io.pickleflow.runtime.binding.TreeBuilder;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic.Kind;
import javax.tools.FileObject;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

/**
 * Generates the {@link ExecutableSpecification} of a compilation holding features, listed for
 * {@link java.util.ServiceLoader}: where its features are, and the glue they bind to through a bridge per glue class:
 * the glue of its sources, and that earlier compilations list in their {@link Index indexes} as far as its
 * {@code @Glue} visibility reaches (library glue in any project, project glue in its own, package glue in its package).
 * Every compilation writes the bridges of its own glue and an index of it, features or not, so that later ones bind to
 * it. The runtime reads the features when a run starts, as they are then, and builds their tree from the glue, so a
 * feature edited or added since compiling runs as it is.
 *
 * <p>Tags give the tree its constraints ({@code @SharedResource}, {@code @Group}) and policies ({@code @PolicyBy},
 * constructed with a generated implementation of the tag's annotation); {@code @Around} methods wrap the lifetimes of
 * their scope, run arounds the run; {@code @Observer} methods observe the run's events.</p>
 *
 * <p>Features are found where the {@value FeatureFiles#OPTION} option says, separated by commas: {@code classpath:x}
 * for {@code x} under the class output, a {@code file:} URI or a path for a directory (a relative path counts from
 * the working directory), or another URI a {@link io.pickleflow.processor.api.FeatureSource} reads, whose features run
 * as read when compiling. Without the option, they are found where the build tool keeps them: under Gradle, in the
 * source set's resources ({@code src/test/resources} for {@code build/classes/java/test}); otherwise in the class
 * output, where Maven copies resources before compiling.</p>
 *
 * <p>Each feature file is checked as editors check it, with the step definitions its package sees and the dialects its
 * {@code # language:} headers name from the class path's dialect jars (English is built in): its errors (including
 * missing required {@code @Meta} tags) are compilation errors; its warnings, such as a step no definition matches, are
 * compilation warnings. Then it is bound as the runtime will bind it: a step matching more than one definition, a step
 * lacking the table or DocString its definition takes, or a constraint read from a placeholder is a compilation error.
 * Features a {@code FeatureSource} reads have no text: their tags are checked on the model, and their unmatched steps
 * warned of.</p>
 *
 * <p>The glue is read in the first round of annotation processing: glue another processor generates later is warned
 * of, not bound, since the specification binds the glue of all features at once.</p>
 */
@ServiceProvider(Processor.class)
public final class PickleFlowProcessor extends AbstractProcessor {

    private static final String SERVICES = "META-INF/services/" + ExecutableSpecification.class.getName();
    private static final String VOCABULARY = "META-INF/pickleflow/vocabulary.json";
    /** Where the bindings are written in the class output. */
    static final String BINDINGS = "META-INF/pickleflow/bindings.json";

    /**
     * The option naming the project being compiled, which sees the {@code PROJECT} and {@code PACKAGE} glue of its
     * earlier compilations; by default, the build directory holding the class output.
     */
    static final String PROJECT_OPTION = "pickleflow.project";

    private boolean done;
    /** What the compilation finds wrong, written when its last round is over. */
    private @Nullable ProblemReport report;
    /** The fingerprint of the vocabulary written, which the report was found with. */
    private @Nullable String fingerprint;
    /** The vocabulary written, saying where the compilation's own step definitions are declared. */
    private @Nullable GherkinVocabulary vocabulary;

    /** Creates a new processor instance for {@link java.util.ServiceLoader}. */
    public PickleFlowProcessor() {}

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
    }

    @Override
    public Set<String> getSupportedOptions() {
        return Set.of(FeatureFiles.OPTION, PROJECT_OPTION);
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (round.processingOver()) {
            writeReport();
            return false;
        }
        if (done) {
            warnOfLaterGlue(round);
            return false;
        }
        done = true;
        ProblemReport problems = problems();
        try {
            generate(round, problems);
        } catch (UncheckedIOException e) {
            problems.glue(JvmProblem.OUTPUT_UNWRITABLE, null, String.valueOf(e.getMessage()));
        } catch (RuntimeException e) {
            // a defect of PickleFlow's: fail the compilation with what happened, not the compiler with a stack trace
            processingEnv.getMessager().printMessage(Kind.ERROR, "PickleFlow failed: " + e + stackTop(e));
        }
        return false;
    }

    private ProblemReport problems() {
        ProblemReport problems = report;
        if (problems == null) {
            problems = new ProblemReport(processingEnv.getMessager(), new SourcePositions(processingEnv));
            problems.classOutput(new FeatureFiles(processingEnv.getFiler(), processingEnv.getMessager())
                    .classOutput());
            report = problems;
        }
        return problems;
    }

    /** Writes what the compilation found wrong, once its rounds are over: nothing is told after it. */
    private void writeReport() {
        ProblemReport problems = report;
        if (problems == null) {
            return; // no round processed anything
        }
        report = null;
        try {
            problems.write(processingEnv.getFiler(), fingerprint);
        } catch (UncheckedIOException e) {
            processingEnv.getMessager().printMessage(Kind.WARNING, "PickleFlow: " + e.getMessage());
        }
    }

    /**
     * Warns of glue another annotation processor generated in a round after the first, which PickleFlow read the glue
     * in: the specifications bind the glue of all features at once, so they cannot wait for more.
     */
    private void warnOfLaterGlue(RoundEnvironment round) {
        ProblemReport problems = problems();
        GlueReader reader = new GlueReader(processingEnv.getElementUtils(), processingEnv.getTypeUtils(),
                problems, glueSources());
        for (TypeElement type : ElementFilter.typesIn(round.getRootElements())) {
            if (reader.declaresGlue(type)) {
                problems.glue(JvmProblem.GLUE_GENERATED_LATE, type, type.getQualifiedName()
                        + " is glue another annotation processor generated after PickleFlow read the glue, in the "
                        + "first round of annotation processing; its methods bind no step");
            } else if (reader.declaresTag(type)) {
                problems.glue(JvmProblem.TAG_GENERATED_LATE, type, type.getQualifiedName()
                        + " is a @Meta tag another annotation processor generated after PickleFlow read the glue, "
                        + "in the first round of annotation processing; it is not bound or indexed");
            }
        }
    }

    private void generate(RoundEnvironment round, ProblemReport problems) {
        GlueReader reader = new GlueReader(processingEnv.getElementUtils(), processingEnv.getTypeUtils(), problems,
                glueSources());
        FeatureFiles featureFiles = new FeatureFiles(processingEnv.getFiler(), processingEnv.getMessager(), problems);
        String project = Index.project(processingEnv.getOptions().get(PROJECT_OPTION), featureFiles.classOutput());
        GlueReader.Glue glue = reader.read(round, Index.read(processingEnv.getElementUtils()), project);
        if (reader.failed()) {
            return;
        }
        // every glue class of the sources gets its bridge, so that later compilations bind to it as library glue
        writeBridges(glue);
        if (!glue.localGlue().isEmpty() || !glue.localTags().isEmpty() || !glue.localConfigured().isEmpty()) {
            write(Index.write(project, glue.localGlue(), glue.localTags(), glue.localConfigured()));
        }
        TagImplementations implementations = new TagImplementations(processingEnv.getTypeUtils(),
                tagTypes(glue));
        List<SpecificationWriter.Tag> tags = tags(glue, problems);
        for (SpecificationWriter.Tag tag : tags) {
            boolean madeFromTag = tag.policy() != null
                    || tag.configurers().stream().anyMatch(GlueReader.Configurer::takesTag);
            if (madeFromTag && glue.localTags().contains(tag.annotation())) {
                // a compilation's own policy and configurer tags are implemented there, for the compilations after it
                implementations.instance(tag.annotation(), CodeBlock.of("values"));
            }
        }
        Path classOutput = featureFiles.classOutput();
        FeatureFiles.Found found = featureFiles.find(processingEnv.getOptions().get(FeatureFiles.OPTION));
        List<FeatureFile> files = found.files();
        if (!glue.localGlue().isEmpty() || !glue.localTags().isEmpty() || !files.isEmpty()) {
            writeVocabulary(glue, files, classOutput);
            writeBindings(glue, tags, files, classOutput);
        }
        if (!files.isEmpty() && check(files, glue, tags, problems)) {
            ClassName name = SpecificationWriter.name(project, classOutput, found.locations());
            write(SpecificationWriter.write(name, project, found.locations(), glue, tags, implementations));
            services(SERVICES, Set.of(name.canonicalName()));
        }
        for (TypeElement annotation : implementations.needed()) {
            if (glue.localTags().contains(annotation)
                    || !compiledElsewhere(TagImplementations.implementationName(annotation), classOutput)) {
                write(implementations.write(annotation));
            }
        }
    }

    /**
     * Checks every feature file as editors check it, then binds it as the runtime will: what would not run is a
     * compilation error, a step only narrowed definitions match a warning.
     *
     * @return whether no file has an error, so that the specification is written
     */
    private boolean check(List<FeatureFile> files, GlueReader.Glue glue, List<SpecificationWriter.Tag> tags,
                          ProblemReport problems) {
        boolean clean = true;
        List<GlueStep> steps = glue.steps();
        Set<String> codes = new LinkedHashSet<>();
        for (FeatureFile file : files) {
            if (file.text() != null) {
                codes.addAll(GherkinSyntaxParser.languages(file.text()));
            }
        }
        GherkinDialects dialects = dialects(codes, problems);
        GherkinVocabulary declared = vocabulary != null ? vocabulary : GherkinVocabulary.builder().build();
        TreeBuilder builder = new TreeBuilder(validationSteps(steps), parameterTypes(glue), validationArounds(glue),
                validationTags(tags));
        Map<String, GherkinLanguage> languages = new HashMap<>();
        for (FeatureFile file : files) {
            String featurePackage = FeaturePaths.packageOf(file.path());
            // PACKAGE glue reaches the features of its package only: each package has the steps it sees
            List<GlueStep> reaching = steps.stream().filter(step -> step.reach().reaches(featurePackage)).toList();
            GherkinLanguage language = languages.computeIfAbsent(featurePackage,
                    pkg -> language(glue, pkg, reaching, dialects));
            List<Feature> features;
            if (file.text() != null) {
                SyntaxTree tree = language.parse(file.text());
                if (!check(file, tree, language, problems, declared)) {
                    clean = false;
                    continue;
                }
                try {
                    // the features of the very parse the diagnostics were reported on
                    features = GherkinParser.features(tree, file.uri());
                } catch (GherkinException e) {
                    problems.built(file, new BuildProblem(BuildProblem.Kind.ERROR,
                            JvmProblem.FEATURE_UNREADABLE.code(), file.path(), 0, 0, String.valueOf(e.getMessage()),
                            Map.of(), Map.of()));
                    clean = false;
                    continue;
                }
            } else {
                // a FeatureSource gives no text to check as editors do: its tags are checked on the model, and the
                // builder warns of the steps no definition matches
                features = file.features();
                if (!checkTags(file, features, glue, language, problems)) {
                    clean = false;
                    continue;
                }
            }
            TreeBuilder.Built built = builder.build(file.path(), file.uri(), features, file.text() != null);
            // what fails one scenario when it runs is still an error at build time
            for (BuildProblem problem : built.problems()) {
                problems.built(file, problem);
                clean &= problem.kind() == BuildProblem.Kind.WARNING;
            }
        }
        return clean;
    }

    /** English and the dialects of {@code codes} the class path's dialect jars hold. */
    private GherkinDialects dialects(Set<String> codes, ProblemReport problems) {
        ClasspathDialects.Found found = ClasspathDialects.find(codes, path -> {
            try {
                return processingEnv.getFiler().getResource(StandardLocation.CLASS_PATH, "", path).openInputStream();
            } catch (IOException | IllegalArgumentException e) {
                return null; // no such file on the class path
            }
        });
        for (String problem : found.problems()) {
            problems.glue(JvmProblem.DIALECT_UNREADABLE, null, "a dialect file cannot be read: " + problem);
        }
        return found.dialects();
    }

    /** All {@code @Meta} tag types known to the compilation, with any constraints or policy they declare. */
    private List<SpecificationWriter.Tag> tags(GlueReader.Glue glue, ProblemReport problems) {
        TagConstraints constraints = new TagConstraints(processingEnv.getElementUtils());
        List<SpecificationWriter.Tag> tags = new ArrayList<>();
        for (GlueReader.TagDeclaration declaration : glue.tags()) {
            TagDefinition.Resource resource = constraints.resource(declaration.element());
            TagDefinition.Pool pool;
            try {
                pool = constraints.pool(declaration.element());
            } catch (IllegalArgumentException e) {
                if (glue.localTags().contains(declaration.element())) {
                    problems.glue(JvmProblem.TAG_POOL_INVALID, declaration.element(), String.valueOf(e.getMessage()));
                }
                continue;
            }
            tags.add(new SpecificationWriter.Tag(declaration.type(), declaration.element(), resource, pool,
                    declaration.policy(), declaration.configurers()));
        }
        return tags;
    }

    /** The tag type of each annotation type the glue's tag types hold, theirs and their nested ones. */
    private Function<TypeElement, @Nullable TagType> tagTypes(GlueReader.Glue glue) {
        Map<String, TagType> byId = new HashMap<>();
        for (GlueReader.TagDeclaration declaration : glue.tags()) {
            collectTagTypes(declaration.type(), byId);
        }
        return annotation -> byId.get(processingEnv.getElementUtils().getBinaryName(annotation).toString());
    }

    private static void collectTagTypes(TagType type, Map<String, TagType> byId) {
        if (byId.putIfAbsent(type.id(), type) == null) {
            for (TagAttribute attribute : type.attributes()) {
                TagType nested = attribute.type().nested();
                if (nested != null) {
                    collectTagTypes(nested, byId);
                }
            }
        }
    }

    // What the runtime binds, for the checks: actions that never run

    private static final StepAction NO_STEP = (lifetime, values, argument) -> { };
    private static final Middleware NO_MIDDLEWARE = Execution::proceed;

    private static List<StepDefinition> validationSteps(List<GlueStep> steps) {
        return steps.stream()
                .map(step -> new StepDefinition(step.stepType(), step.filter(),
                        SpecificationWriter.featurePackage(step.reach()), SpecificationWriter.docStringTypes(step),
                        NO_STEP, List.of()))
                .toList();
    }

    private static List<ParameterTypeDefinition> parameterTypes(GlueReader.Glue glue) {
        List<ParameterTypeDefinition> definitions = new ArrayList<>();
        for (GlueReader.Converter converter : glue.converters()) {
            if (converter.kind() == GlueReader.ConverterKind.PARAMETER_TYPE && converter.parameterType() != null) {
                definitions.add(new ParameterTypeDefinition(converter.parameterType(),
                        SpecificationWriter.featurePackage(converter.reach())));
            }
        }
        return definitions;
    }

    private static List<AroundDefinition> validationArounds(GlueReader.Glue glue) {
        return glue.arounds().stream()
                .map(around -> new AroundDefinition(around.scope(), around.order(), around.filter(),
                        SpecificationWriter.featurePackage(around.reach()), NO_MIDDLEWARE, List.of()))
                .toList();
    }

    /** The tags, their policies only reading a tag's values as the generated ones will. */
    private static List<TagDefinition> validationTags(List<SpecificationWriter.Tag> tags) {
        return tags.stream()
                .map(tag -> new TagDefinition(tag.type(), tag.resource(), tag.pool(), tag.policy() == null ? null
                        : new TagDefinition.Policy(tag.policy().order(), tag.policy().filter(), written -> {
                            TagValues.values(tag.type(), written);
                            return NO_MIDDLEWARE;
                        }), tag.configurers().stream()
                        .map(configurer -> new TagDefinition.ConfigurerBinding(configurer.order(),
                                configurer.filter(), written -> {
                                    TagValues.values(tag.type(), written);
                                    return execution -> { };
                                }))
                        .toList()))
                .toList();
    }

    /**
     * Whether {@code name} is on the class path, compiled by another compilation, such as a library's or the main code
     * of these tests: its class is then that one, not written again. A class in this compilation's own output is an
     * earlier build's, written again.
     */
    private boolean compiledElsewhere(ClassName name, @Nullable Path classOutput) {
        TypeElement existing = processingEnv.getElementUtils().getTypeElement(name.canonicalName());
        if (existing == null || classOutput == null) {
            return false;
        }
        JavaFileObject file = processingEnv.getElementUtils().getFileObjectOf(existing);
        if (file == null || !"file".equals(file.toUri().getScheme())) {
            return file != null;
        }
        return !Path.of(file.toUri()).toAbsolutePath().normalize().startsWith(classOutput.toAbsolutePath().normalize());
    }

    private static List<GlueSource> glueSources() {
        return ServiceLoader.load(GlueSource.class, PickleFlowProcessor.class.getClassLoader())
                .stream()
                .map(ServiceLoader.Provider::get)
                .toList();
    }

    private static String stackTop(Throwable e) {
        StackTraceElement[] trace = e.getStackTrace();
        return trace.length == 0 ? "" : " at " + trace[0];
    }

    /** The language of the features a package holds: the glue reaching it, every tag type, and the dialects. */
    private static GherkinLanguage language(GlueReader.Glue glue, String featurePackage, List<GlueStep> steps,
                                            GherkinDialects dialects) {
        return GherkinLanguage.builder()
                .vocabulary(GherkinVocabulary.builder()
                        .dialects(dialects)
                        // the steps with their @Where and tag filters, so the files are checked as editors check them
                        .stepTypes(steps.stream().map(GlueStep::stepType).toList())
                        .tagTypes(glue.tags().stream().map(GlueReader.TagDeclaration::type).toList())
                        .replaceParameterTypes(glue.parameterTypes(featurePackage))
                        .docStringTypes(glue.docStringTypes(featurePackage))
                        .build())
                .build();
    }

    /** Writes the bridge of every glue class of the sources. */
    private void writeBridges(GlueReader.Glue glue) {
        List<GlueStep> steps = glue.steps();
        Map<TypeElement, List<GlueStep>> stepsByOwner = new HashMap<>();
        for (GlueStep step : steps) {
            stepsByOwner.computeIfAbsent(step.owner(), owner -> new ArrayList<>()).add(step);
        }
        Map<TypeElement, List<GlueReader.Converter>> convertersByOwner = new HashMap<>();
        for (GlueReader.Converter converter : glue.converters()) {
            convertersByOwner.computeIfAbsent(converter.owner(), owner -> new ArrayList<>()).add(converter);
        }
        Map<TypeElement, List<GlueReader.GlueAround>> aroundsByOwner = new HashMap<>();
        for (GlueReader.GlueAround around : glue.arounds()) {
            aroundsByOwner.computeIfAbsent(around.owner(), owner -> new ArrayList<>()).add(around);
        }
        Map<TypeElement, List<GlueReader.GlueObserver>> observersByOwner = new HashMap<>();
        for (GlueReader.GlueObserver observer : glue.observers()) {
            observersByOwner.computeIfAbsent(observer.owner(), owner -> new ArrayList<>()).add(observer);
        }
        BridgeWriter bridgeWriter = new BridgeWriter(processingEnv.getTypeUtils());
        for (TypeElement owner : glue.localGlue()) {
            write(bridgeWriter.write(owner, stepsByOwner.getOrDefault(owner, List.of()),
                    convertersByOwner.getOrDefault(owner, List.of()), aroundsByOwner.getOrDefault(owner, List.of()),
                    observersByOwner.getOrDefault(owner, List.of())));
        }
    }

    /**
     * Reports what is wrong in a feature file, as editors would.
     *
     * @return whether the file has no error
     */
    private static boolean check(FeatureFile file, SyntaxTree tree, GherkinLanguage language, ProblemReport problems,
                                 GherkinVocabulary declared) {
        boolean clean = true;
        for (Diagnostic diagnostic : language.diagnostics(tree)) {
            clean &= diagnostic.severity() != Diagnostic.Severity.ERROR;
            problems.feature(file, tree, diagnostic, declared);
        }
        return clean;
    }

    /**
     * Reports what is wrong with the tags of features read from a model, as {@link #check} does for a file's text.
     *
     * @return whether they have no error
     */
    private static boolean checkTags(FeatureFile file, List<Feature> features, GlueReader.Glue glue,
                                     GherkinLanguage language, ProblemReport problems) {
        MetaTagValidator validator = MetaTagValidator.of(glue.tags().stream()
                        .map(GlueReader.TagDeclaration::type)
                        .toList())
                .valueSyntax(language.valueSyntax());
        boolean clean = true;
        for (MetaTagViolation violation : validator.validate(features)) {
            clean &= violation.kind() == MetaTagViolation.Kind.DEPRECATED;
            problems.violation(file, violation);
        }
        return clean;
    }

    private void write(JavaFile file) {
        try {
            file.writeTo(processingEnv.getFiler());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file.packageName() + "." + file.typeSpec().name(), e);
        }
    }

    private void services(String resource, Set<String> classes) {
        try {
            FileObject services = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "",
                    resource);
            try (Writer writer = new OutputStreamWriter(services.openOutputStream(), StandardCharsets.UTF_8)) {
                for (String name : classes) {
                    writer.write(name);
                    writer.write('\n');
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + resource, e);
        }
    }

    /**
     * Writes the vocabulary, its own step and tag types naming where they are declared, relative to it: a class
     * output that is no directory (or a compiler other than javac) leaves those places out.
     */
    private void writeVocabulary(GlueReader.Glue glue, List<FeatureFile> files, @Nullable Path classOutput) {
        GherkinDialects dialects = dialectsFor(files);
        SourcePositions positions = new SourcePositions(processingEnv);
        Path directory = classOutput == null ? null : classOutput.resolve(VOCABULARY).getParent();
        Function<Element, @Nullable SourceLocation> sources = element -> positions.source(element, directory);
        GherkinVocabulary base = buildVocabulary(glue, dialects, null, sources);
        String fingerprint = VocabularyJson.sha256(VocabularyJson.write(Vocabularies.write(base)));
        GherkinVocabulary exported = buildVocabulary(glue, dialects,
                new GherkinVocabulary.Origin("pickleflow-processor", Instant.now().toString(), fingerprint), sources);
        this.fingerprint = fingerprint;
        this.vocabulary = exported;
        String json = VocabularyJson.write(Vocabularies.write(exported));
        try {
            FileObject resource = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "",
                    VOCABULARY);
            try (Writer writer = new OutputStreamWriter(resource.openOutputStream(), StandardCharsets.UTF_8)) {
                writer.write(json);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + VOCABULARY, e);
        }
    }

    /** The compilation's arounds, observers, policies, configurers, locks and pools, for tools that know no Java. */
    private void writeBindings(GlueReader.Glue glue, List<SpecificationWriter.Tag> tags, List<FeatureFile> files,
                               @Nullable Path classOutput) {
        SourcePositions positions = new SourcePositions(processingEnv);
        Path directory = classOutput == null ? null : classOutput.resolve(BINDINGS).getParent();
        String fingerprint = this.fingerprint;
        Bindings bindings = BindingsWriter.of(glue, tags, fingerprint == null ? "" : fingerprint,
                files.stream().map(FeatureFile::path).toList(), element -> positions.source(element, directory));
        try {
            FileObject resource = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "",
                    BINDINGS);
            try (Writer writer = new OutputStreamWriter(resource.openOutputStream(), StandardCharsets.UTF_8)) {
                writer.write(VocabularyJson.write(bindings.write()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + BINDINGS, e);
        }
    }

    private GherkinDialects dialectsFor(List<FeatureFile> files) {
        Set<String> codes = new LinkedHashSet<>();
        for (FeatureFile file : files) {
            if (file.text() != null) {
                codes.addAll(GherkinSyntaxParser.languages(file.text()));
            }
        }
        if (codes.isEmpty()) {
            return GherkinDialects.standard();
        }
        return ClasspathDialects.find(codes, path -> {
            try {
                return processingEnv.getFiler().getResource(StandardLocation.CLASS_PATH, "", path).openInputStream();
            } catch (IOException | IllegalArgumentException e) {
                return null;
            }
        }).dialects();
    }

    private static GherkinVocabulary buildVocabulary(GlueReader.Glue glue, GherkinDialects dialects,
                                                     GherkinVocabulary.@Nullable Origin origin,
                                                     Function<Element, @Nullable SourceLocation> sources) {
        Map<String, TagType> tagTypes = new LinkedHashMap<>();
        for (GlueReader.TagDeclaration declaration : glue.tags()) {
            TagType type = declaration.type();
            tagTypes.putIfAbsent(type.id(), type.source() != null ? type
                    : type.withSource(sources.apply(declaration.element())));
        }
        Map<String, StepType> stepTypes = new LinkedHashMap<>();
        for (GlueStep step : glue.steps()) {
            StepType type = step.stepType();
            stepTypes.putIfAbsent(type.id(), type.source() != null ? type
                    : type.withSource(sources.apply(step.method())));
        }
        GherkinVocabulary.Builder builder = GherkinVocabulary.builder()
                .dialects(dialects)
                .tagTypes(tagTypes.values())
                .stepTypes(stepTypes.values());
        Set<String> docStringTypes = new LinkedHashSet<>();
        List<GherkinVocabulary.Converter> converters = new ArrayList<>();
        for (GlueReader.Converter converter : glue.converters()) {
            ParameterTypeSchema parameterType = converter.parameterType();
            if (converter.kind() == GlueReader.ConverterKind.PARAMETER_TYPE && parameterType != null) {
                builder.parameterType(parameterType.source() != null ? parameterType
                        : parameterType.withSource(sources.apply(converter.method())));
                continue;
            }
            GherkinVocabulary.Converter.Kind kind = switch (converter.kind()) {
                case DOC_STRING_TYPE -> GherkinVocabulary.Converter.Kind.DOC_STRING;
                case DATA_TABLE_TYPE -> GherkinVocabulary.Converter.Kind.DATA_TABLE;
                case DEFAULT, PARAMETER_TYPE -> GherkinVocabulary.Converter.Kind.DEFAULT;
            };
            if (converter.kind() == GlueReader.ConverterKind.DOC_STRING_TYPE) {
                docStringTypes.addAll(converter.contentTypes());
            }
            List<String> served = glue.steps().stream().filter(step -> serves(converter, step))
                    .map(step -> step.stepType().id()).distinct().toList();
            String contentTypes = String.join(",", converter.contentTypes());
            converters.add(new GherkinVocabulary.Converter(kind, contentTypes,
                    ElementAnnotations.simpleType(converter.type()), served, sources.apply(converter.method())));
        }
        return builder.docStringTypes(docStringTypes).converters(converters).origin(origin).build();
    }

    /** Whether {@code step} may run through {@code converter}: for a capture, its table, or its DocString. */
    private static boolean serves(GlueReader.Converter converter, GlueStep step) {
        for (GlueReader.Conversion conversion : step.conversions()) {
            GlueReader.Converter through = switch (conversion) {
                case GlueReader.Conversion.Converted converted -> converted.converter();
                case GlueReader.Conversion.Defaulted defaulted -> defaulted.converter();
                default -> null;
            };
            if (converter.equals(through)) {
                return true;
            }
        }
        GlueReader.TableConversion table = step.table();
        if (table != null && (converter.equals(table.converter()) || converter.equals(table.defaultConverter()))) {
            return true;
        }
        GlueReader.DocConversion docString = step.docString();
        return docString != null && (docString.converters().contains(converter)
                || converter.equals(docString.defaultConverter()));
    }

}
