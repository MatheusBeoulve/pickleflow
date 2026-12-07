package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import io.avaje.spi.ServiceProvider;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.GherkinException;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Problem;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.RunHooks;
import io.pickleflow.processor.FeatureFiles.FeatureFile;
import io.pickleflow.processor.GlueReader.GlueStep;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Messager;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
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
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Generates an {@link ExecutableSpecification} per feature file, listed for {@link java.util.ServiceLoader}, bound to
 * the glue the compilation sees through a bridge per glue class: the glue of its sources, and that earlier
 * compilations list in their {@link Index indexes} as far as its {@code @Glue} visibility reaches (library glue in any
 * project, project glue in its own, package glue in its package). Every compilation writes the bridges of its own glue
 * and an index of it, features or not, so that later ones bind to it.
 *
 * <p>Tags give the tree its constraints ({@code @SharedResource}, {@code @Group}) and policies ({@code @PolicyBy},
 * constructed with a generated implementation of the tag's annotation); {@code @Around} methods wrap the lifetimes of
 * their scope; run arounds and {@code @Observer} methods become the compilation's {@link RunHooks}, also listed for
 * {@link java.util.ServiceLoader}.</p>
 *
 * <p>Features are read where the {@value FeatureFiles#OPTION} option says, separated by commas: {@code classpath:x}
 * for {@code x} under the class output, a {@code file:} URI or a path for a directory (a relative path counts from
 * the working directory), or another URI a {@link io.pickleflow.processor.api.FeatureSource} reads. Without the
 * option, they are read where the build tool keeps them: under Gradle, from the source set's resources
 * ({@code src/test/resources} for {@code build/classes/java/test}); otherwise from the class output, where Maven
 * copies resources before compiling.</p>
 *
 * <p>Build tools recompile when Java sources change, not when only a feature file does. A specification generated
 * from a feature file's text therefore checks, when its features are read, that the file it can read is still that
 * text, and fails the run when it is not, rather than running the feature as it was. To have Gradle compile again
 * when a feature changes, declare the features an input of compiling:</p>
 *
 * <pre>{@code
 * tasks.named("compileTestJava") { inputs.dir("src/test/resources/features") }
 * }</pre>
 *
 * <p>Maven compiles again when it is run with {@code clean}.</p>
 *
 * <p>Each feature file is checked as editors check it, with the step definitions its package sees: its errors (including
 * missing required {@code @Meta} tags) are compilation errors, and the file is then not generated; its warnings, such as
 * a step no definition matches, are compilation warnings. Features a {@code FeatureSource} reads have no text: their tags
 * are checked on the model, and their unmatched steps warned of.</p>
 *
 * <p>The glue is read in the first round of annotation processing: glue another processor generates later is warned
 * of, not bound, since the specifications bind the glue of all features at once.</p>
 *
 * <p>A specification is in the package of its file's directory (each name made a Java identifier), named after its
 * file, such as {@code features.CheckoutSpecification} for {@code features/checkout.feature}.</p>
 */
@ServiceProvider(Processor.class)
public final class PickleFlowProcessor extends AbstractProcessor {

    private static final String SERVICES = "META-INF/services/" + ExecutableSpecification.class.getName();
    private static final String HOOK_SERVICES = "META-INF/services/" + RunHooks.class.getName();

    /**
     * The option naming the project being compiled, which sees the {@code PROJECT} and {@code PACKAGE} glue of its
     * earlier compilations; by default, the build directory holding the class output.
     */
    static final String PROJECT_OPTION = "pickleflow.project";

    private boolean done;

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
            return false;
        }
        if (done) {
            warnOfLaterGlue(round);
            return false;
        }
        done = true;
        Messager messager = processingEnv.getMessager();
        try {
            generate(round, messager);
        } catch (UncheckedIOException e) {
            messager.printMessage(Kind.ERROR, "PickleFlow: " + e.getMessage());
        } catch (RuntimeException e) {
            // a defect of PickleFlow's: fail the compilation with what happened, not the compiler with a stack trace
            messager.printMessage(Kind.ERROR, "PickleFlow failed: " + e + stackTop(e));
        }
        return false;
    }

    /**
     * Warns of glue another annotation processor generated in a round after the first, which PickleFlow read the glue
     * in: the specifications bind the glue of all features at once, so they cannot wait for more.
     */
    private void warnOfLaterGlue(RoundEnvironment round) {
        GlueReader reader = new GlueReader(processingEnv.getElementUtils(), processingEnv.getTypeUtils(),
                processingEnv.getMessager());
        for (TypeElement type : ElementFilter.typesIn(round.getRootElements())) {
            if (reader.declaresGlue(type)) {
                processingEnv.getMessager().printMessage(Kind.WARNING, "PickleFlow: " + type.getQualifiedName()
                        + " is glue another annotation processor generated after PickleFlow read the glue, in the "
                        + "first round of annotation processing; its methods bind no step", type);
            } else if (reader.declaresTag(type)) {
                processingEnv.getMessager().printMessage(Kind.WARNING, "PickleFlow: " + type.getQualifiedName()
                        + " is a @Meta tag another annotation processor generated after PickleFlow read the glue, "
                        + "in the first round of annotation processing; it is not bound or indexed", type);
            }
        }
    }

    private void generate(RoundEnvironment round, Messager messager) {
        GlueReader reader = new GlueReader(processingEnv.getElementUtils(), processingEnv.getTypeUtils(), messager);
        FeatureFiles featureFiles = new FeatureFiles(processingEnv.getFiler(), messager);
        String project = Index.project(processingEnv.getOptions().get(PROJECT_OPTION), featureFiles.classOutput());
        GlueReader.Glue glue = reader.read(round, Index.read(processingEnv.getElementUtils()), project);
        if (reader.failed()) {
            return;
        }
        List<GlueStep> steps = glue.steps();
        // every glue class of the sources gets its bridge, so that later compilations bind to it as library glue
        writeBridges(glue);
        if (!glue.localGlue().isEmpty() || !glue.localTags().isEmpty()) {
            write(Index.write(project, glue.localGlue(), glue.localTags()));
        }
        List<FeatureFile> files = featureFiles.find(processingEnv.getOptions().get(FeatureFiles.OPTION));
        if (files.isEmpty()) {
            return;
        }
        Map<String, GlueStep> byId = new LinkedHashMap<>();
        for (GlueStep step : steps) {
            byId.put(step.stepType().id(), step);
        }
        Map<String, GherkinLanguage> languages = new HashMap<>();
        DefaultGherkin gherkin = DefaultGherkin.builder().dialects(GherkinDialects.builtIn()).build();
        TagConstraints constraints = new TagConstraints(processingEnv.getElementUtils(), glue.tags());
        TagImplementations implementations = new TagImplementations(processingEnv.getElementUtils());
        Set<String> classNames = new HashSet<>();
        Set<String> featurePackages = new HashSet<>();
        Set<String> generated = new TreeSet<>();
        for (FeatureFile file : files) {
            ClassName name = Names.specification(file.path(), classNames);
            String featurePackage = name.packageName();
            // PACKAGE glue reaches the features of its package only: each package has the steps it sees
            List<GlueStep> reaching = steps.stream().filter(step -> step.reach().reaches(featurePackage)).toList();
            GherkinLanguage language = languages.computeIfAbsent(featurePackage,
                    pkg -> language(glue, pkg, reaching));
            // the editor applies no @Where: when a step is narrowed, which definition runs is decided per scenario
            boolean narrowed = reaching.stream().anyMatch(step -> step.filter() != null);
            List<Feature> features;
            if (file.text() != null) {
                if (!check(file.path(), language.parse(file.text()), language, narrowed, messager)) {
                    continue;
                }
                try {
                    features = gherkin.parse(file.text(), file.uri());
                } catch (GherkinException e) {
                    messager.printMessage(Kind.ERROR, "PickleFlow: " + file.path() + ": " + e.getMessage());
                    continue;
                }
            } else {
                // a FeatureSource gives no text to check as editors do: its tags are checked on the model, and the
                // writer warns of the steps no definition matches
                features = file.features();
                if (!checkTags(file.path(), features, glue, language, messager)) {
                    continue;
                }
            }
            SpecificationWriter.Written written;
            try {
                written = SpecificationWriter.write(file.path(), file.uri(), name, features, file.text(),
                        language.stepMatcher(),
                        byId, glue.arounds().stream().filter(around -> around.reach().reaches(featurePackage))
                                .toList(), constraints, implementations);
            } catch (SpecificationWriter.StepError e) {
                messager.printMessage(Kind.ERROR, "PickleFlow: " + e.getMessage());
                continue;
            } catch (IllegalArgumentException e) {
                messager.printMessage(Kind.ERROR, "PickleFlow: " + file.path() + ": " + e.getMessage());
                continue;
            }
            for (String warning : written.warnings()) {
                messager.printMessage(Kind.WARNING, "PickleFlow: " + warning);
            }
            write(written.file());
            generated.add(name.canonicalName());
            featurePackages.add(featurePackage);
        }
        Path classOutput = featureFiles.classOutput();
        for (TypeElement annotation : implementations.needed()) {
            if (!compiledElsewhere(TagImplementations.implementationName(annotation), classOutput)) {
                write(implementations.write(annotation));
            }
        }
        if (!generated.isEmpty()) {
            services(SERVICES, generated);
            List<GlueReader.GlueAround> runArounds = glue.arounds().stream()
                    .filter(around -> around.scope().equals(GlueReader.RUN) && reachesAny(around.reach(),
                            featurePackages))
                    .toList();
            List<GlueReader.GlueObserver> observers = glue.observers().stream()
                    .filter(observer -> reachesAny(observer.reach(), featurePackages))
                    .toList();
            if (!runArounds.isEmpty() || !observers.isEmpty()) {
                JavaFile hooks = RunHooksWriter.write(project, generated, runArounds, observers);
                write(hooks);
                services(HOOK_SERVICES, Set.of(hooks.packageName() + "." + hooks.typeSpec().name()));
            }
        }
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

    private static String stackTop(Throwable e) {
        StackTraceElement[] trace = e.getStackTrace();
        return trace.length == 0 ? "" : " at " + trace[0];
    }

    /** Whether run-wide glue reaches a run of these features: when it reaches one of them. */
    private static boolean reachesAny(GlueReader.Reach reach, Set<String> featurePackages) {
        return featurePackages.stream().anyMatch(reach::reaches);
    }

    /** The language of the features a package holds: the glue reaching it, and every tag type. */
    private static GherkinLanguage language(GlueReader.Glue glue, String featurePackage, List<GlueStep> steps) {
        return GherkinLanguage.builder()
                .vocabulary(GherkinVocabulary.builder()
                        .dialects(GherkinDialects.builtIn())
                        // SpecificationWriter checks @Where / @Meta filters per scenario and reports its own diagnostics
                        .stepTypes(steps.stream().map(step -> step.stepType().withWhere("")).toList())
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
     * Reports what is wrong in a feature file, as editors would, except when steps are narrowed whether a step matches
     * more than one definition (which the specification writer decides per scenario).
     *
     * @return whether the file has no error
     */
    private static boolean check(String path, SyntaxTree tree, GherkinLanguage language, boolean narrowed,
                                 Messager messager) {
        boolean clean = true;
        for (Diagnostic diagnostic : language.diagnostics(tree)) {
            if (narrowed && diagnostic.problem() == Problem.STEP_AMBIGUOUS) {
                continue;
            }
            boolean error = diagnostic.severity() == Diagnostic.Severity.ERROR;
            clean &= !error;
            messager.printMessage(error ? Kind.ERROR : Kind.WARNING, "PickleFlow: " + path + ":"
                    + tree.line(diagnostic.offset()) + ":" + tree.column(diagnostic.offset()) + ": "
                    + diagnostic.message() + " [" + diagnostic.problem() + "]");
        }
        return clean;
    }

    /**
     * Reports what is wrong with the tags of features read from a model, as {@link #check} does for a file's text.
     *
     * @return whether they have no error
     */
    private static boolean checkTags(String path, List<Feature> features, GlueReader.Glue glue,
                                     GherkinLanguage language, Messager messager) {
        MetaTagValidator validator = MetaTagValidator.of(glue.tags().stream()
                        .map(GlueReader.TagDeclaration::type)
                        .toList())
                .valueSyntax(language.valueSyntax());
        boolean clean = true;
        for (MetaTagViolation violation : validator.validate(features)) {
            boolean error = violation.kind() != MetaTagViolation.Kind.DEPRECATED;
            clean &= !error;
            messager.printMessage(error ? Kind.ERROR : Kind.WARNING, "PickleFlow: " + path + ":" + violation.line()
                    + (violation.column() > 0 ? ":" + violation.column() : "") + ": @" + violation.tag() + ": "
                    + violation.message() + " [" + violation.kind() + "]");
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
}
