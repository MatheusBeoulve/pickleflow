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
import java.util.LinkedHashSet;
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

    private boolean done;

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
    }

    @Override
    public Set<String> getSupportedOptions() {
        return Set.of(FeatureFiles.OPTION);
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
        GlueReader.Glue glue = reader.read(round);
        List<GlueStep> steps = glue.steps();
        List<FeatureFile> files = new FeatureFiles(processingEnv.getFiler(), messager)
                .find(processingEnv.getOptions().get(FeatureFiles.OPTION));
        if (files.isEmpty() || reader.failed()) {
            return;
        }
        Map<String, GlueStep> byId = new LinkedHashMap<>();
        for (GlueStep step : steps) {
            byId.put(step.stepType().id(), step);
        }
        GherkinLanguage language = GherkinLanguage.builder()
                .vocabulary(GherkinVocabulary.builder()
                        .stepTypes(steps.stream().map(GlueStep::stepType).toList())
                        .tagTypes(glue.tags().stream().map(GlueReader.TagDeclaration::type).toList())
                        .replaceParameterTypes(glue.parameterTypes())
                        .docStringTypes(glue.docStringTypes())
                        .build())
                .build();
        DefaultGherkin gherkin = DefaultGherkin.standard();
        TagConstraints constraints = new TagConstraints(processingEnv.getElementUtils(), glue.tags());
        TagImplementations implementations = new TagImplementations(processingEnv.getElementUtils());
        // the editor applies no @Where: when a step is narrowed, which definition runs is decided per scenario here
        boolean narrowed = steps.stream().anyMatch(step -> step.filter() != null);
        Set<String> classNames = new HashSet<>();
        Set<String> generated = new TreeSet<>();
        Set<TypeElement> bridges = new LinkedHashSet<>();
        for (FeatureFile file : files) {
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
            ClassName name = Names.specification(file.path(), classNames);
            SpecificationWriter.Written written;
            try {
                written = SpecificationWriter.write(file.path(), file.uri(), name, features, language.stepMatcher(),
                        byId, glue.arounds(), constraints, implementations);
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
            bridges.addAll(written.bridged());
        }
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
        BridgeWriter bridgeWriter = new BridgeWriter(processingEnv.getTypeUtils());
        for (TypeElement owner : bridges) {
            write(bridgeWriter.write(owner, stepsByOwner.getOrDefault(owner, List.of()),
                    convertersByOwner.getOrDefault(owner, List.of()), aroundsByOwner.getOrDefault(owner, List.of())));
        }
        for (TypeElement annotation : implementations.needed()) {
            write(implementations.write(annotation));
        }
        if (!generated.isEmpty()) {
            services(generated);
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

    private void services(Set<String> specifications) {
        try {
            FileObject services = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "",
                    SERVICES);
            try (Writer writer = new OutputStreamWriter(services.openOutputStream(), StandardCharsets.UTF_8)) {
                for (String specification : specifications) {
                    writer.write(specification);
                    writer.write('\n');
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + SERVICES, e);
        }
    }
}
