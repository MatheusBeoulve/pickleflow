package io.github.pickleflow.indexer;

import io.github.pickleflow.gherkin.dialect.classpath.ClasspathDialects;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.rules.GlueExports;
import io.github.pickleflow.glue.rules.GlueReader;
import io.github.pickleflow.glue.rules.JvmProblems;
import io.github.pickleflow.indexer.api.FeatureSource;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FeatureLocation;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.CompositeIndex;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassTooLargeException;
import org.objectweb.asm.MethodTooLargeException;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;

import static io.github.pickleflow.indexer.ClassIndexes.indexLocalClasses;
import static io.github.pickleflow.indexer.ClassIndexes.loadExternalIndexes;
import static io.github.pickleflow.indexer.ClassIndexes.writeJandexIndex;
import static io.github.pickleflow.indexer.ClassIndexes.writeProjectMarker;
import static io.github.pickleflow.indexer.FeatureChecks.checkFeatures;

/**
 * Polyglot JVM bytecode indexer and specification generator powered by Jandex and ASM.
 *
 * <p>Operates directly on compiled {@code .class} files from Java, Kotlin, Groovy, and Scala without {@code javac}
 * annotation processing, {@code Set.of("*")} wildcards, or a second compilation pass:</p>
 *
 * <ol>
 *     <li>Indexes local classes with Jandex and writes {@code META-INF/jandex.idx} + project marker;</li>
 *     <li>Merges dependency {@code META-INF/jandex.idx} files via {@link CompositeIndex};</li>
 *     <li>Discovers glue, converters, hooks, observers, and {@code @Meta} tags through the shared {@link GlueReader}
 *     over a {@link JandexGlueBackend};</li>
 *     <li>Emits direct bridge, tag implementation, and specification {@code .class} bytecode via ASM;</li>
 *     <li>Validates {@code .feature} files in parallel with a shared {@link StepMatcher};</li>
 *     <li>Streams {@code vocabulary.json}, {@code bindings.json}, {@code diagnostics.json}, and code catalogs.</li>
 * </ol>
 *
 * @since 0.1.0
 */
public final class PickleFlowIndexer {

    /** Jandex index resource path written to each indexed output directory/jar. */
    public static final String JANDEX_INDEX = "META-INF/jandex.idx";
    /** Project identity resource path used to scope {@code PROJECT} and {@code PACKAGE} glue across jars. */
    public static final String PROJECT_MARKER = "META-INF/pickleflow/project.txt";
    /** ServiceLoader registration path for the generated {@link ExecutableSpecification}. */
    public static final String SERVICES = "META-INF/services/" + ExecutableSpecification.class.getName();
    /** Exported vocabulary JSON resource path. */
    public static final String VOCABULARY = "META-INF/pickleflow/vocabulary.json";
    /** Exported bindings JSON resource path. */
    public static final String BINDINGS = "META-INF/pickleflow/bindings.json";
    /** Exported diagnostics JSON resource path. */
    public static final String DIAGNOSTICS = "META-INF/pickleflow/diagnostics.json";
    /** Exported problem-code catalogs directory. */
    public static final String CATALOGS = "META-INF/pickleflow/catalogs/";

    private static final String PRODUCER = "pickleflow-indexer";

    /**
     * Configuration for one {@link PickleFlowIndexer#run(Options)} execution.
     *
     * @param project           logical project name scoping {@code PROJECT} and {@code PACKAGE} glue
     * @param classesDirs       compiled {@code .class} directories to index (Java, Kotlin, Groovy, etc.)
     * @param outputDir         directory receiving {@code META-INF/jandex.idx}, bridge/spec classes, and JSON exports
     * @param classpath         dependency directories and jars (for {@code META-INF/jandex.idx} and dialects)
     * @param featureDirs       explicit feature directories, read from where they are when a run starts; empty to
     *                          find the features among the class path resources instead
     * @param classpathPrefixes optional classpath prefixes when auto-discovering features
     * @param parallel          whether to parse and check feature files in parallel
     * @param dialects          optional additional {@link GlueDialect}s beyond {@link ServiceLoader}
     * @param featureUris       optional non-file feature URIs handled by {@link FeatureSource} SPI
     * @param resourceDirs      the source directories the build copies to the class path, such as
     *                          {@code src/test/resources}: where features are found when {@code featureDirs} is empty.
     *                          Empty to guess them from {@code classesDirs}
     * @param library           whether the classes are a library's: its glue is indexed for the projects using it, and
     *                          no features are read and no specification is generated, so none ships with it
     */
    public record Options(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                          List<Path> featureDirs, List<String> classpathPrefixes, boolean parallel,
                          List<GlueDialect> dialects, List<String> featureUris,
                          List<Path> resourceDirs, boolean library) {

        /** Validates and defensively copies lists. */
        public Options {
            Objects.requireNonNull(project, "project");
            classesDirs = List.copyOf(Objects.requireNonNull(classesDirs, "classesDirs"));
            Objects.requireNonNull(outputDir, "outputDir");
            classpath = List.copyOf(Objects.requireNonNull(classpath, "classpath"));
            featureDirs = List.copyOf(Objects.requireNonNull(featureDirs, "featureDirs"));
            classpathPrefixes = List.copyOf(Objects.requireNonNull(classpathPrefixes, "classpathPrefixes"));
            dialects = List.copyOf(Objects.requireNonNull(dialects, "dialects"));
            featureUris = List.copyOf(Objects.requireNonNull(featureUris, "featureUris"));
            resourceDirs = List.copyOf(Objects.requireNonNull(resourceDirs, "resourceDirs"));
        }

        /** Options for the tests of a project, with its resource directories guessed from {@code classesDirs}. */
        public Options(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                       List<Path> featureDirs, List<String> classpathPrefixes, boolean parallel,
                       List<GlueDialect> dialects, List<String> featureUris) {
            this(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    dialects, featureUris, List.of(), false);
        }

        /** Convenience constructor without {@code featureUris}. */
        public Options(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                       List<Path> featureDirs, List<String> classpathPrefixes, boolean parallel,
                       List<GlueDialect> dialects) {
            this(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    dialects, List.of());
        }

        /**
         * Creates options for standard Gradle/Maven output layouts.
         *
         * @param project     logical project name
         * @param classesDirs compiled class directories
         * @param outputDir   output directory for generated classes and metadata
         * @param classpath   dependency classpath entries
         * @param featureDirs explicit feature directories, or empty for auto-discovery
         * @return configured options with parallel checking enabled
         */
        public static Options of(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                                 List<Path> featureDirs) {
            return new Options(project, classesDirs, outputDir, classpath, featureDirs, List.of(), true,
                    List.of(), List.of());
        }

        /**
         * @param dirs the source directories the build copies to the class path
         * @return these options, finding features in {@code dirs} when no feature directory is given
         */
        public Options withResourceDirs(List<Path> dirs) {
            return new Options(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    dialects, featureUris, dirs, library);
        }

        /**
         * @return these options for a library's classes: glue indexed for other projects, no features, no
         *         specification
         */
        public Options asLibrary() {
            return new Options(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    dialects, featureUris, resourceDirs, true);
        }
    }

    /** Phase timing breakdown (nanoseconds) returned in {@link Result}. */
    public record Stats(int indexedClasses, int glueClasses, int steps, int converters, int features,
                        int emittedClasses, long indexNanos, long readGlueNanos, long checkFeaturesNanos,
                        long emitBytecodeNanos, long emitJsonNanos) {

        /** Total elapsed time across all phases. */
        public long totalNanos() {
            return indexNanos + readGlueNanos + checkFeaturesNanos + emitBytecodeNanos + emitJsonNanos;
        }
    }

    /** Outcome of one {@link PickleFlowIndexer#run(Options)} execution. */
    public record Result(boolean success, List<String> errors, List<String> warnings,
                         @Nullable String specificationClass, Stats stats) {

        /** Defensively copies message lists. */
        public Result {
            errors = List.copyOf(errors);
            warnings = List.copyOf(warnings);
        }
    }

    private PickleFlowIndexer() {}

    /**
     * Runs the full Jandex + ASM indexing, validation, bytecode emission, and JSON export pipeline.
     *
     * @param options execution options
     * @return structured result with diagnostics, generated specification class name, and phase timings
     */
    public static Result run(Options options) {
        Objects.requireNonNull(options, "options");
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<DiagnosticReport.Diagnostic> diagnostics = new ArrayList<>();

        GeneratedOutput output = new GeneratedOutput(options.outputDir());
        output.removePrevious();
        try {
            return run(options, output, errors, warnings, diagnostics);
        } finally {
            output.writeManifest();
        }
    }

    private static Result run(Options options, GeneratedOutput output, List<String> errors, List<String> warnings,
                              List<DiagnosticReport.Diagnostic> diagnostics) {
        long t0 = System.nanoTime();
        Index localIndex = indexLocalClasses(options.classesDirs());
        writeProjectMarker(output, options.project());
        writeJandexIndex(output, localIndex);
        Map<DotName, String> externalProjects = new HashMap<>();
        List<IndexView> views = new ArrayList<>();
        views.add(localIndex);
        loadExternalIndexes(options.classpath(), options.classesDirs(), views, externalProjects,
                errors, warnings, diagnostics);
        IndexView composite = views.size() == 1 ? localIndex : CompositeIndex.create(views);
        Set<DotName> localClassNames = new HashSet<>();
        for (ClassInfo info : localIndex.getKnownClasses()) {
            localClassNames.add(info.name());
        }
        long t1 = System.nanoTime();

        List<GlueDialect> available = new ArrayList<>(loadGlueDialects());
        available.addAll(options.dialects());
        Glue<ClassInfo, MethodInfo> glue;
        GherkinDialects dialects;
        List<FeatureFinder.FeatureFile> files;
        FeatureFinder.Found found;
        GherkinVocabulary vocabulary = null;
        String fingerprint = "";
        long t2;
        long checkNanos = 0;
        long emitBytecodeNanos = 0;
        long emitJsonNanos = 0;
        int emittedClasses = 0;
        String specClassName = null;

        try (ClasspathLookup lookup = new ClasspathLookup(options.classpath(), warnings)) {
            JandexGlueBackend backend = new JandexGlueBackend(composite,
                    new JandexAnnotationModel(composite, lookup::open), localClassNames, externalProjects,
                    options.project());
            GlueReader<ClassInfo, MethodInfo, AnnotationInstance> reader = new GlueReader<>(backend, available);
            glue = reader.read();
            BytecodeSourcePositions positions = new BytecodeSourcePositions(options.classesDirs(), lookup::open);
            for (DiagnosticReport.Diagnostic diagnostic : GlueExports.diagnostics(glue, backend, positions)) {
                (diagnostic.severity() == DiagnosticReport.Severity.ERROR ? errors : warnings).add(diagnostic.message());
                diagnostics.add(diagnostic);
            }
            t2 = System.nanoTime();

            Path primaryClasses = options.classesDirs().isEmpty() ? null : options.classesDirs().get(0);
            try {
                found = options.library() ? new FeatureFinder.Found(List.of(), List.of())
                        : FeatureFinder.find(options.featureDirs(), primaryClasses, options.resourceDirs(),
                                options.classpathPrefixes(), options.featureUris(), loadFeatureSources());
            } catch (RuntimeException e) {
                String msg = Objects.requireNonNullElse(e.getMessage(), e.toString());
                errors.add(msg);
                diagnostics.add(new DiagnosticReport.Diagnostic(JvmProblem.FEATURE_UNREADABLE.code(),
                        DiagnosticReport.Severity.ERROR, msg, null, Map.of(), List.of()));
                found = new FeatureFinder.Found(List.of(), List.of());
            }
            files = found.files();

            dialects = files.isEmpty() ? GherkinDialects.standard()
                    : loadDialects(files, options.classpath(), errors, warnings);

            boolean glueRuns = glue.problems().stream()
                    .noneMatch(problem -> problem.problem().severity() == DiagnosticReport.Severity.ERROR);
            if (glueRuns) {
                long j0 = System.nanoTime();
                if (!glue.localGlue().isEmpty() || !glue.localTags().isEmpty() || !files.isEmpty()) {
                    List<String> featurePaths = files.stream().map(FeatureFinder.FeatureFile::path).toList();
                    GherkinVocabulary base = GlueExports.vocabulary(glue, backend, dialects, null, featurePaths,
                            positions);
                    fingerprint = IndexerJson.sha256(IndexerJson.write(Vocabularies.write(base)));
                    vocabulary = new GherkinVocabulary(base.dialects(), base.tagTypes(), base.stepTypes(),
                            base.parameterTypes(), base.docStringTypes(), base.converters(),
                            new GherkinVocabulary.Origin(PRODUCER, Instant.now().toString(), fingerprint,
                                    featureRoots(files, output.file(VOCABULARY))));
                    writeJson(output.file(VOCABULARY), Vocabularies.write(vocabulary));
                    writeJson(output.file(BINDINGS), GlueExports.bindings(glue, backend, PRODUCER, fingerprint,
                            featurePaths, positions).write());
                }
                emitJsonNanos += System.nanoTime() - j0;

                long c0 = System.nanoTime();
                boolean clean = true;
                if (!files.isEmpty()) {
                    GherkinVocabulary declared = vocabulary != null ? vocabulary : GherkinVocabulary.builder().build();
                    clean = checkFeatures(files, glue, options.project(), dialects, declared, options.parallel(),
                            errors, warnings, diagnostics);
                }
                checkNanos = System.nanoTime() - c0;

                long b0 = System.nanoTime();
                emittedClasses += writeBridges(output, glue, lookup::open);

                Map<DotName, TagType> tagTypeMap = new HashMap<>();
                for (TagDeclaration<ClassInfo> tag : glue.tags()) {
                    collectTagTypes(tag.type(), tagTypeMap);
                }
                BytecodeTagWriter tagWriter = new BytecodeTagWriter(composite, tagTypeMap::get);
                for (TagDeclaration<ClassInfo> tag : glue.tags()) {
                    boolean madeFromTag = tag.policy() != null
                            || tag.configurers().stream().anyMatch(Configurer::takesTag);
                    if (madeFromTag && localClassNames.contains(tag.declaration().name())) {
                        tagWriter.need(tag.declaration().name());
                    }
                }

                if (!files.isEmpty() && clean) {
                    String name = BytecodeSpecificationWriter.className(options.project(), found.locations());
                    byte[] specBytes = specification(name, found.locations(), glue, tagWriter, errors, diagnostics);
                    if (specBytes != null) {
                        specClassName = name;
                        writeClass(output, specClassName, specBytes);
                        emittedClasses++;
                        writeText(output.file(SERVICES), specClassName + "\n");
                    }
                }

                for (DotName tagName : tagWriter.needed()) {
                    String tagImpl = AsmTypes.tagImplBinaryName(tagName.toString());
                    if (localClassNames.contains(tagName) || !lookup.has(tagImpl.replace('.', '/') + ".class")) {
                        ClassInfo tagInfo = composite.getClassByName(tagName);
                        if (tagInfo != null) {
                            writeClass(output, tagImpl, tagWriter.write(tagInfo));
                            emittedClasses++;
                        }
                    }
                }
                emitBytecodeNanos = System.nanoTime() - b0;
            }
        }

        long j1 = System.nanoTime();
        writeDiagnosticsAndCatalogs(output, fingerprint, diagnostics, available);
        emitJsonNanos += System.nanoTime() - j1;

        Stats stats = new Stats(localClassNames.size(), glue.localGlue().size(), glue.steps().size(),
                glue.converters().size(), files.size(), emittedClasses,
                t1 - t0, t2 - t1, checkNanos, emitBytecodeNanos, emitJsonNanos);
        return new Result(errors.isEmpty(), errors, warnings, specClassName, stats);
    }

    /**
     * The directories holding the feature files read from disk, each a URI reference relative to {@code vocabulary}'s
     * directory: those the module's glue applies to. Features read from elsewhere, such as through a
     * {@code FeatureSource}, have no directory to name.
     */
    static List<String> featureRoots(List<FeatureFinder.FeatureFile> files, Path vocabulary) {
        Path base = Objects.requireNonNull(vocabulary.toAbsolutePath().normalize().getParent(), "a vocabulary's directory");
        Set<String> roots = new TreeSet<>();
        for (FeatureFinder.FeatureFile feature : files) {
            Path file = feature.file();
            if (file == null) {
                continue;
            }
            Path root = file.toAbsolutePath().normalize();
            for (int i = feature.path().split("/").length; i > 0 && root != null; i--) {
                root = root.getParent();
            }
            if (root != null) {
                roots.add(uriReference(base, root));
            }
        }
        return List.copyOf(roots);
    }

    /** {@code directory} as a URI reference from {@code base}, ending in {@code /}; absolute when none is relative. */
    private static String uriReference(Path base, Path directory) {
        try {
            String relative = base.relativize(directory).toString().replace(directory.getFileSystem().getSeparator(),
                    "/");
            return new URI(null, null, relative.isEmpty() ? "./" : relative + "/", null).toASCIIString();
        } catch (IllegalArgumentException | URISyntaxException e) {
            // on another root, such as another Windows drive
            return directory.toUri().toASCIIString();
        }
    }

    /**
     * The specification's bytes, or {@code null} with an error when the features read when compiling are too large
     * for one class to hold.
     */
    private static byte @Nullable [] specification(String name, List<FeatureLocation> locations,
                                                   Glue<ClassInfo, MethodInfo> glue, BytecodeTagWriter tagWriter,
                                                   List<String> errors,
                                                   List<DiagnosticReport.Diagnostic> diagnostics) {
        try {
            return BytecodeSpecificationWriter.write(name, locations, glue, tagWriter);
        } catch (ClassTooLargeException | MethodTooLargeException e) {
            String message = "the features read when compiling are too large for the generated specification "
                    + name + " to hold (" + e.getMessage() + "): split them across more feature URIs";
            errors.add(message);
            diagnostics.add(new DiagnosticReport.Diagnostic(JvmProblem.SPECIFICATION_TOO_LARGE.code(),
                    DiagnosticReport.Severity.ERROR, message, null, Map.of(), List.of()));
            return null;
        }
    }

    private static int writeBridges(GeneratedOutput output, Glue<ClassInfo, MethodInfo> glue,
                                    JandexAnnotationModel.ClassBytesLookup lookup) {
        Map<DotName, List<GlueStep<ClassInfo, MethodInfo>>> stepsByOwner = new HashMap<>();
        for (GlueStep<ClassInfo, MethodInfo> step : glue.steps()) {
            stepsByOwner.computeIfAbsent(step.owner().name(), k -> new ArrayList<>()).add(step);
        }
        Map<DotName, List<Converter<ClassInfo, MethodInfo>>> convsByOwner = new HashMap<>();
        for (Converter<ClassInfo, MethodInfo> conv : glue.converters()) {
            convsByOwner.computeIfAbsent(conv.owner().name(), k -> new ArrayList<>()).add(conv);
        }
        Map<DotName, List<Hook<ClassInfo, MethodInfo>>> aroundsByOwner = new HashMap<>();
        for (Hook<ClassInfo, MethodInfo> around : glue.hooks()) {
            aroundsByOwner.computeIfAbsent(around.owner().name(), k -> new ArrayList<>()).add(around);
        }
        Map<DotName, List<Observer<ClassInfo, MethodInfo>>> observersByOwner = new HashMap<>();
        for (Observer<ClassInfo, MethodInfo> observer : glue.observers()) {
            observersByOwner.computeIfAbsent(observer.owner().name(), k -> new ArrayList<>()).add(observer);
        }
        int count = 0;
        for (ClassInfo owner : glue.localGlue()) {
            DotName name = owner.name();
            byte[] bytes = BytecodeBridgeWriter.write(owner,
                    stepsByOwner.getOrDefault(name, List.of()),
                    convsByOwner.getOrDefault(name, List.of()),
                    aroundsByOwner.getOrDefault(name, List.of()),
                    observersByOwner.getOrDefault(name, List.of()),
                    lookup);
            writeClass(output, AsmTypes.bridgeBinaryName(name.toString()), bytes);
            count++;
        }
        return count;
    }

    private static GherkinDialects loadDialects(List<FeatureFinder.FeatureFile> files, List<Path> classpath,
                                                List<String> errors, List<String> warnings) {
        Set<String> codes = new LinkedHashSet<>();
        for (FeatureFinder.FeatureFile file : files) {
            if (file.text() != null) {
                codes.addAll(GherkinSyntaxParser.languages(file.text()));
            }
        }
        if (codes.isEmpty()) {
            return GherkinDialects.standard();
        }
        try (ClasspathLookup lookup = new ClasspathLookup(classpath, warnings)) {
            ClasspathDialects.Found found = ClasspathDialects.find(codes, lookup::open);
            errors.addAll(found.problems());
            return found.dialects();
        }
    }

    private static void collectTagTypes(TagType type, Map<DotName, TagType> byName) {
        DotName key = DotName.createSimple(type.id());
        if (byName.putIfAbsent(key, type) == null) {
            type.attributes().forEach(attr -> {
                TagType nested = attr.type().nested();
                if (nested != null) {
                    collectTagTypes(nested, byName);
                }
            });
        }
    }

    private static void writeDiagnosticsAndCatalogs(GeneratedOutput output, String fingerprint,
                                                    List<DiagnosticReport.Diagnostic> diagnostics,
                                                    List<GlueDialect> dialects) {
        writeJson(output.file(DIAGNOSTICS),
                DiagnosticReports.write(new DiagnosticReport(PRODUCER, fingerprint, diagnostics)));
        List<CodeCatalog> catalogs = new ArrayList<>(List.of(JvmProblems.catalog(), InterchangeDiagnostics.catalog()));
        for (GlueDialect dialect : dialects) {
            CodeCatalog catalog = dialect.problemCodes();
            if (catalog != null) {
                catalogs.add(catalog);
            }
        }
        catalogs.sort(Comparator.comparing(CodeCatalog::owner));
        for (CodeCatalog catalog : catalogs) {
            writeJson(output.file(CATALOGS + catalog.owner() + ".json"), CodeCatalogs.write(catalog));
        }
    }

    private static void writeClass(GeneratedOutput output, String binaryName, byte[] bytes) {
        Path file = output.file(binaryName.replace('.', '/') + ".class");
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    private static void writeJson(Path file, Map<String, ?> data) {
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = new BufferedWriter(
                    new OutputStreamWriter(Files.newOutputStream(file), StandardCharsets.UTF_8))) {
                IndexerJson.writeTo(data, writer);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    static void writeText(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    private static List<GlueDialect> loadGlueDialects() {
        return ServiceLoader.load(GlueDialect.class, PickleFlowIndexer.class.getClassLoader())
                .stream()
                .map(ServiceLoader.Provider::get)
                .toList();
    }

    private static List<FeatureSource> loadFeatureSources() {
        return ServiceLoader.load(FeatureSource.class, PickleFlowIndexer.class.getClassLoader())
                .stream()
                .map(ServiceLoader.Provider::get)
                .toList();
    }
}
