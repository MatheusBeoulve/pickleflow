package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import io.avaje.spi.ServiceProvider;
import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.GherkinException;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.Problem;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.RunHooks;
import io.pickleflow.processor.FeatureFiles.FeatureFile;
import io.pickleflow.processor.GlueReader.GlueStep;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Messager;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic.Kind;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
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
 * the step definitions of the compilation's sources through a bridge per glue class.
 *
 * <p>Features are read where the {@value FeatureFiles#OPTION} option says, separated by commas: {@code classpath:x}
 * for {@code x} under the class output, a {@code file:} URI or a path for a directory (a relative path counts from
 * the working directory), or another URI a {@link io.pickleflow.processor.api.FeatureSource} reads. Without the
 * option, they are read from the class output, where Maven copies resources before compiling.</p>
 *
 * <p>Each feature file is checked as editors check it, with the compilation's step definitions: its errors are
 * compilation errors, and the file is then not generated; its warnings, such as a step no definition matches, are
 * compilation warnings. A specification is in the package of its file's directory (each name made a Java identifier),
 * named after its file, such as {@code features.CheckoutSpecification} for {@code features/checkout.feature}.</p>
 */
@ServiceProvider(Processor.class)
public final class PickleFlowProcessor extends AbstractProcessor {

    private static final String SERVICES = "META-INF/services/" + ExecutableSpecification.class.getName();
    private static final String HOOK_SERVICES = "META-INF/services/" + RunHooks.class.getName();

    /**
     * The option naming the project being compiled, for {@code PROJECT} and {@code PACKAGE} glue; by default, the build
     * directory holding the class output.
     */
    static final String PROJECT_OPTION = "pickleflow.project";

    private boolean done;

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
        if (done || round.processingOver()) {
            return false;
        }
        done = true;
        Messager messager = processingEnv.getMessager();
        try {
            generate(round, messager);
        } catch (UncheckedIOException e) {
            messager.printMessage(Kind.ERROR, "PickleFlow: " + e.getMessage());
        }
        return false;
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
        DefaultGherkin gherkin = DefaultGherkin.standard();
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
            GherkinLanguage language = languages.computeIfAbsent(featurePackage, ignored -> language(glue, reaching));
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
                features = file.features();
            }
            SpecificationWriter.Written written;
            try {
                written = SpecificationWriter.write(file.path(), file.uri(), name, features, language.stepMatcher(),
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
        for (TypeElement annotation : implementations.needed()) {
            write(implementations.write(annotation));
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

    /** Whether run-wide glue reaches a run of these features: when it reaches one of them. */
    private static boolean reachesAny(GlueReader.Reach reach, Set<String> featurePackages) {
        return featurePackages.stream().anyMatch(reach::reaches);
    }

    /** The language of the features a package holds: the glue reaching it, and every tag type. */
    private static GherkinLanguage language(GlueReader.Glue glue, List<GlueStep> steps) {
        return GherkinLanguage.builder()
                .vocabulary(GherkinVocabulary.builder()
                        .stepTypes(steps.stream().map(GlueStep::stepType).toList())
                        .tagTypes(glue.tags().stream().map(GlueReader.TagDeclaration::type).toList())
                        .replaceParameterTypes(glue.parameterTypes())
                        .docStringTypes(glue.docStringTypes())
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
     * Reports what is wrong in a feature file, as editors would, but whether every feature carries its required tags,
     * which builds do not check yet, and, when steps are narrowed, whether a step matches more than one definition,
     * which the specification writer decides per scenario.
     *
     * @return whether the file has no error
     */
    private static boolean check(String path, SyntaxTree tree, GherkinLanguage language, boolean narrowed,
                                 Messager messager) {
        boolean clean = true;
        for (Diagnostic diagnostic : language.diagnostics(tree)) {
            if (diagnostic.problem() == Problem.META_TAG_MISSING
                    || (narrowed && diagnostic.problem() == Problem.STEP_AMBIGUOUS)) {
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
