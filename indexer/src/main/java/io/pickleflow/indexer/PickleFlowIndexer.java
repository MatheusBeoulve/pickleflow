package io.pickleflow.indexer;

import io.pickleflow.gherkin.jvm.ClasspathDialects;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.GherkinException;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.indexer.api.FeatureSource;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.parser.GherkinParser;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.interchange.InterchangeDiagnostics;
import io.pickleflow.interchange.bindings.Bindings;
import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.interchange.catalog.CodeCatalogs;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.pickleflow.interchange.diagnostic.DiagnosticReports;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.StepAction;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import io.pickleflow.runtime.binding.BuildProblem;
import io.pickleflow.runtime.binding.FeaturePaths;
import io.pickleflow.runtime.binding.JvmProblem;
import io.pickleflow.runtime.binding.TreeBuilder;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.CompositeIndex;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.IndexReader;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.IndexWriter;
import org.jboss.jandex.Indexer;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassTooLargeException;
import org.objectweb.asm.MethodTooLargeException;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Polyglot JVM bytecode indexer and specification generator powered by Jandex and ASM.
 *
 * <p>Operates directly on compiled {@code .class} files from Java, Kotlin, Groovy, and Scala without {@code javac}
 * annotation processing, {@code Set.of("*")} wildcards, or a second compilation pass:</p>
 *
 * <ol>
 *     <li>Indexes local classes with Jandex and writes {@code META-INF/jandex.idx} + project marker;</li>
 *     <li>Merges dependency {@code META-INF/jandex.idx} files via {@link CompositeIndex};</li>
 *     <li>Discovers glue, converters, hooks, observers, and {@code @Meta} tags through {@link JandexGlueReader};</li>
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
    private static final StepAction NO_STEP = (lifetime, values, argument) -> { };
    private static final Middleware NO_MIDDLEWARE = Execution::proceed;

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
     * @param glueSources       optional additional {@link BytecodeGlueSource}s beyond {@link ServiceLoader}
     * @param featureUris       optional non-file feature URIs handled by {@link FeatureSource} SPI
     * @param resourceDirs      the source directories the build copies to the class path, such as
     *                          {@code src/test/resources}: where features are found when {@code featureDirs} is empty.
     *                          Empty to guess them from {@code classesDirs}
     * @param library           whether the classes are a library's: its glue is indexed for the projects using it, and
     *                          no features are read and no specification is generated, so none ships with it
     */
    public record Options(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                          List<Path> featureDirs, List<String> classpathPrefixes, boolean parallel,
                          List<BytecodeGlueSource> glueSources, List<String> featureUris,
                          List<Path> resourceDirs, boolean library) {

        /** Validates and defensively copies lists. */
        public Options {
            Objects.requireNonNull(project, "project");
            classesDirs = List.copyOf(Objects.requireNonNull(classesDirs, "classesDirs"));
            Objects.requireNonNull(outputDir, "outputDir");
            classpath = List.copyOf(Objects.requireNonNull(classpath, "classpath"));
            featureDirs = List.copyOf(Objects.requireNonNull(featureDirs, "featureDirs"));
            classpathPrefixes = List.copyOf(Objects.requireNonNull(classpathPrefixes, "classpathPrefixes"));
            glueSources = List.copyOf(Objects.requireNonNull(glueSources, "glueSources"));
            featureUris = List.copyOf(Objects.requireNonNull(featureUris, "featureUris"));
            resourceDirs = List.copyOf(Objects.requireNonNull(resourceDirs, "resourceDirs"));
        }

        /** Options for the tests of a project, with its resource directories guessed from {@code classesDirs}. */
        public Options(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                       List<Path> featureDirs, List<String> classpathPrefixes, boolean parallel,
                       List<BytecodeGlueSource> glueSources, List<String> featureUris) {
            this(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    glueSources, featureUris, List.of(), false);
        }

        /** Convenience constructor without {@code featureUris}. */
        public Options(String project, List<Path> classesDirs, Path outputDir, List<Path> classpath,
                       List<Path> featureDirs, List<String> classpathPrefixes, boolean parallel,
                       List<BytecodeGlueSource> glueSources) {
            this(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    glueSources, List.of());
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
                    glueSources, featureUris, dirs, library);
        }

        /**
         * @return these options for a library's classes: glue indexed for other projects, no features, no
         *         specification
         */
        public Options asLibrary() {
            return new Options(project, classesDirs, outputDir, classpath, featureDirs, classpathPrefixes, parallel,
                    glueSources, featureUris, resourceDirs, true);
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

        List<BytecodeGlueSource> sources = new ArrayList<>(loadGlueSources());
        sources.addAll(options.glueSources());
        JandexGlueReader.Glue glue;
        JandexGlueReader reader;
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
            reader = new JandexGlueReader(composite, externalProjects, options.project(), sources, lookup::open);
            glue = reader.read(localClassNames);
            BytecodeSourcePositions positions = new BytecodeSourcePositions(options.classesDirs(), lookup::open);
            for (JandexGlueReader.Problem problem : reader.problems()) {
                String msg = problem.owner() == null ? problem.message()
                        : problem.owner().name() + (problem.method() == null ? "" : "#" + problem.method().name())
                                + ": " + problem.message();
                errors.add(msg);
                DiagnosticReport.Location loc = problem.owner() == null ? null
                        : positions.diagnosticLocation(problem.owner().name(), problem.method());
                diagnostics.add(new DiagnosticReport.Diagnostic(problem.diagnosticCode(),
                        DiagnosticReport.Severity.ERROR, msg, loc, problem.arguments(), List.of(), problem.lists()));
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

            if (!reader.failed()) {
                long j0 = System.nanoTime();
                if (!glue.localGlue().isEmpty() || !glue.localTags().isEmpty() || !files.isEmpty()) {
                    GherkinVocabulary base = buildVocabulary(glue, dialects, null, positions);
                    fingerprint = IndexerJson.sha256(IndexerJson.write(Vocabularies.write(base)));
                    vocabulary = new GherkinVocabulary(base.dialects(), base.tagTypes(), base.stepTypes(),
                            base.parameterTypes(), base.docStringTypes(), base.converters(),
                            new GherkinVocabulary.Origin(PRODUCER, Instant.now().toString(), fingerprint));
                    writeJson(output.file(VOCABULARY), Vocabularies.write(vocabulary));
                    writeJson(output.file(BINDINGS), buildBindings(glue, fingerprint, files, positions).write());
                }
                emitJsonNanos += System.nanoTime() - j0;

                long c0 = System.nanoTime();
                boolean clean = true;
                if (!files.isEmpty()) {
                    GherkinVocabulary declared = vocabulary != null ? vocabulary : GherkinVocabulary.builder().build();
                    clean = checkFeatures(files, glue, dialects, declared, options.parallel(),
                            errors, warnings, diagnostics);
                }
                checkNanos = System.nanoTime() - c0;

                long b0 = System.nanoTime();
                emittedClasses += writeBridges(output, glue, lookup::open);

                Map<DotName, TagType> tagTypeMap = new HashMap<>();
                for (JandexGlueReader.TagDeclaration tag : glue.tags()) {
                    collectTagTypes(tag.type(), tagTypeMap);
                }
                BytecodeTagWriter tagWriter = new BytecodeTagWriter(composite, tagTypeMap::get);
                for (JandexGlueReader.TagDeclaration tag : glue.tags()) {
                    boolean madeFromTag = tag.policy() != null
                            || tag.configurers().stream().anyMatch(JandexGlueReader.Configurer::takesTag);
                    if (madeFromTag && localClassNames.contains(tag.info().name())) {
                        tagWriter.need(tag.info().name());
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
        writeDiagnosticsAndCatalogs(output, fingerprint, diagnostics, sources);
        emitJsonNanos += System.nanoTime() - j1;

        Stats stats = new Stats(localClassNames.size(), glue.localGlue().size(), glue.steps().size(),
                glue.converters().size(), files.size(), emittedClasses,
                t1 - t0, t2 - t1, checkNanos, emitBytecodeNanos, emitJsonNanos);
        return new Result(errors.isEmpty(), errors, warnings, specClassName, stats);
    }

    private static Index indexLocalClasses(List<Path> classesDirs) {
        Indexer indexer = new Indexer();
        for (Path dir : classesDirs) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                List<Path> classFiles = walk
                        .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".class"))
                        .filter(p -> !isGeneratedArtifact(dir, p))
                        .sorted()
                        .toList();
                for (Path file : classFiles) {
                    try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
                        indexer.index(in);
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException("cannot index classes under " + dir, e);
            }
        }
        return indexer.complete();
    }

    private static boolean isGeneratedArtifact(Path root, Path classFile) {
        String name = classFile.getFileName().toString();
        if (name.endsWith("__PickleFlow.class") || name.endsWith("__Tag.class")) {
            return true;
        }
        String rel = root.relativize(classFile).toString().replace('\\', '/');
        return rel.startsWith("pickleflow/specification/") || rel.startsWith("pickleflow/index/");
    }

    private static void writeJandexIndex(GeneratedOutput output, Index index) {
        Path file = output.file(JANDEX_INDEX);
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file))) {
                new IndexWriter(out).write(index);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    private static void writeProjectMarker(GeneratedOutput output, String project) {
        writeText(output.file(PROJECT_MARKER), project + "\n");
    }

    /**
     * Adds the Jandex indexes of the class path entries to {@code views}. An entry PickleFlow indexed, which carries
     * its {@value #PROJECT_MARKER}, holds glue the build needs: an index of it that cannot be read is an error, else
     * its {@code @Glue(LIBRARY)} steps would just be undefined. Another entry's index only helps resolve types, so
     * that one is a warning.
     */
    private static void loadExternalIndexes(List<Path> classpath, List<Path> localDirs, List<IndexView> views,
                                            Map<DotName, String> externalProjects, List<String> errors,
                                            List<String> warnings, List<DiagnosticReport.Diagnostic> diagnostics) {
        Set<Path> localSet = new HashSet<>();
        for (Path dir : localDirs) {
            localSet.add(dir.toAbsolutePath().normalize());
        }
        for (Path entry : classpath) {
            Path normalized = entry.toAbsolutePath().normalize();
            if (localSet.contains(normalized) || !Files.exists(normalized)) {
                continue;
            }
            if (Files.isDirectory(normalized)) {
                Path idxFile = normalized.resolve(JANDEX_INDEX);
                if (!Files.isRegularFile(idxFile)) {
                    continue;
                }
                Path marker = normalized.resolve(PROJECT_MARKER);
                String project = null;
                try {
                    project = Files.isRegularFile(marker) ? Files.readString(marker, StandardCharsets.UTF_8).strip()
                            : null;
                    Index idx;
                    try (InputStream in = new BufferedInputStream(Files.newInputStream(idxFile))) {
                        idx = new IndexReader(in).read();
                    }
                    addExternal(views, externalProjects, idx, project);
                } catch (IOException | RuntimeException e) {
                    unreadableIndex(normalized, project != null, e, errors, warnings, diagnostics);
                }
            } else if (normalized.getFileName().toString().endsWith(".jar")) {
                boolean pickleflow = false;
                try (JarFile jar = new JarFile(normalized.toFile())) {
                    JarEntry entryIdx = jar.getJarEntry(JANDEX_INDEX);
                    if (entryIdx == null) {
                        continue;
                    }
                    JarEntry marker = jar.getJarEntry(PROJECT_MARKER);
                    pickleflow = marker != null;
                    String project = null;
                    if (marker != null) {
                        try (InputStream in = jar.getInputStream(marker)) {
                            project = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
                        }
                    }
                    Index idx;
                    try (InputStream in = new BufferedInputStream(jar.getInputStream(entryIdx))) {
                        idx = new IndexReader(in).read();
                    }
                    addExternal(views, externalProjects, idx, project);
                } catch (IOException | RuntimeException e) {
                    unreadableIndex(normalized, pickleflow, e, errors, warnings, diagnostics);
                }
            }
        }
    }

    private static void addExternal(List<IndexView> views, Map<DotName, String> externalProjects, Index idx,
                                    @Nullable String project) {
        views.add(idx);
        for (ClassInfo info : idx.getKnownClasses()) {
            externalProjects.putIfAbsent(info.name(), project == null ? "" : project);
        }
    }

    private static void unreadableIndex(Path entry, boolean pickleflow, Exception cause, List<String> errors,
                                        List<String> warnings, List<DiagnosticReport.Diagnostic> diagnostics) {
        String reason = Objects.requireNonNullElse(cause.getMessage(), cause.getClass().getSimpleName());
        JvmProblem problem;
        String message;
        if (pickleflow) {
            problem = JvmProblem.LIBRARY_INDEX_UNREADABLE;
            message = "cannot read " + JANDEX_INDEX + " of the PickleFlow library " + entry + ": " + reason
                    + ". Its glue is missing from this build: rebuild the library with the PickleFlow version this "
                    + "build uses";
            errors.add(message);
        } else {
            problem = JvmProblem.CLASSPATH_ENTRY_UNREADABLE;
            message = "cannot read " + JANDEX_INDEX + " of " + entry + ": " + reason
                    + ". Its classes are left out of the index";
            warnings.add(message);
        }
        diagnostics.add(new DiagnosticReport.Diagnostic(problem.code(),
                pickleflow ? DiagnosticReport.Severity.ERROR : DiagnosticReport.Severity.WARNING, message,
                new DiagnosticReport.Location(entry.toUri().toASCIIString(), null), Map.of(), List.of()));
    }

    /**
     * The specification's bytes, or {@code null} with an error when the features read when compiling are too large
     * for one class to hold.
     */
    private static byte @Nullable [] specification(String name, List<FeatureLocation> locations,
                                                   JandexGlueReader.Glue glue, BytecodeTagWriter tagWriter,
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

    private static int writeBridges(GeneratedOutput output, JandexGlueReader.Glue glue,
                                    JandexAnnotationModel.ClassBytesLookup lookup) {
        Map<DotName, List<JandexGlueReader.GlueStep>> stepsByOwner = new HashMap<>();
        for (JandexGlueReader.GlueStep step : glue.steps()) {
            stepsByOwner.computeIfAbsent(step.owner().name(), k -> new ArrayList<>()).add(step);
        }
        Map<DotName, List<JandexGlueReader.Converter>> convsByOwner = new HashMap<>();
        for (JandexGlueReader.Converter conv : glue.converters()) {
            convsByOwner.computeIfAbsent(conv.owner().name(), k -> new ArrayList<>()).add(conv);
        }
        Map<DotName, List<JandexGlueReader.GlueAround>> aroundsByOwner = new HashMap<>();
        for (JandexGlueReader.GlueAround around : glue.arounds()) {
            aroundsByOwner.computeIfAbsent(around.owner().name(), k -> new ArrayList<>()).add(around);
        }
        Map<DotName, List<JandexGlueReader.GlueObserver>> observersByOwner = new HashMap<>();
        for (JandexGlueReader.GlueObserver observer : glue.observers()) {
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

    private record FileResult(boolean clean, List<String> errors, List<String> warnings,
                              List<DiagnosticReport.Diagnostic> diagnostics) {}

    private static boolean checkFeatures(List<FeatureFinder.FeatureFile> files, JandexGlueReader.Glue glue,
                                         GherkinDialects dialects, GherkinVocabulary declared, boolean parallel,
                                         List<String> errors, List<String> warnings,
                                         List<DiagnosticReport.Diagnostic> diagnostics) {
        TreeBuilder builder = new TreeBuilder(validationSteps(glue.steps()), parameterTypes(glue),
                validationArounds(glue), validationTags(glue.tags()));
        Map<String, GherkinLanguage> languages = new ConcurrentHashMap<>();
        List<FileResult> results = (parallel && files.size() > 1 ? files.parallelStream() : files.stream())
                .map(file -> checkOneFile(file, glue, dialects, declared, builder, languages))
                .toList();
        boolean clean = true;
        for (FileResult result : results) {
            clean &= result.clean();
            errors.addAll(result.errors());
            warnings.addAll(result.warnings());
            diagnostics.addAll(result.diagnostics());
        }
        return clean;
    }

    private static FileResult checkOneFile(FeatureFinder.FeatureFile file, JandexGlueReader.Glue glue,
                                           GherkinDialects dialects, GherkinVocabulary declared,
                                           TreeBuilder builder, Map<String, GherkinLanguage> languages) {
        List<String> fileErrors = new ArrayList<>();
        List<String> fileWarnings = new ArrayList<>();
        List<DiagnosticReport.Diagnostic> fileDiags = new ArrayList<>();
        String featurePackage = FeaturePaths.packageOf(file.path());
        GherkinLanguage language = languages.computeIfAbsent(featurePackage, pkg -> {
            List<StepType> reaching = glue.steps().stream()
                    .filter(s -> s.reach().reaches(pkg))
                    .map(JandexGlueReader.GlueStep::stepType)
                    .toList();
            return GherkinLanguage.builder()
                    .vocabulary(GherkinVocabulary.builder()
                            .dialects(dialects)
                            .stepTypes(reaching)
                            .tagTypes(glue.tags().stream().map(JandexGlueReader.TagDeclaration::type).toList())
                            .replaceParameterTypes(glue.parameterTypes(pkg))
                            .docStringTypes(glue.docStringTypes(pkg))
                            .build())
                    .stepMatcher(builder.matcher(pkg))
                    .build();
        });
        List<Feature> features;
        String text = file.text();
        boolean fromText = text != null;
        if (text != null) {
            SyntaxTree tree = language.parse(text);
            boolean clean = true;
            for (Diagnostic diagnostic : language.diagnostics(tree)) {
                boolean error = diagnostic.severity() == Diagnostic.Severity.ERROR;
                clean &= !error;
                String msg = file.path() + ":" + tree.line(diagnostic.offset()) + ":" + tree.column(diagnostic.offset())
                        + ": " + diagnostic.message() + " [" + InterchangeDiagnostics.OWNER + "/"
                        + diagnostic.problem() + "]";
                if (error) {
                    fileErrors.add(msg);
                } else {
                    fileWarnings.add(msg);
                }
                fileDiags.add(InterchangeDiagnostics.of(diagnostic, tree, file.uri().toASCIIString(), declared));
            }
            if (!clean) {
                return new FileResult(false, fileErrors, fileWarnings, fileDiags);
            }
            try {
                features = GherkinParser.features(tree, file.uri());
            } catch (GherkinException e) {
                String msg = file.path() + ": " + e.getMessage();
                fileErrors.add(msg);
                fileDiags.add(new DiagnosticReport.Diagnostic(JvmProblem.FEATURE_UNREADABLE.code(),
                        DiagnosticReport.Severity.ERROR, msg, null, Map.of(), List.of()));
                return new FileResult(false, fileErrors, fileWarnings, fileDiags);
            }
        } else {
            features = file.features();
            MetaTagValidator validator = MetaTagValidator.of(glue.tags().stream()
                    .map(JandexGlueReader.TagDeclaration::type)
                    .toList());
            boolean clean = true;
            for (MetaTagViolation violation : validator.validate(features)) {
                boolean warning = violation.kind() == MetaTagViolation.Kind.DEPRECATED;
                clean &= warning;
                String msg = file.path() + ": " + violation.message();
                if (warning) {
                    fileWarnings.add(msg);
                } else {
                    fileErrors.add(msg);
                }
                DiagnosticReport.Region region = violation.line() > 0
                        ? new DiagnosticReport.Region(violation.line(), Math.max(1, violation.column()),
                                violation.line(), Math.max(1, violation.column()))
                        : null;
                fileDiags.add(new DiagnosticReport.Diagnostic(
                        warning ? "gherkin/DEPRECATED_TAG" : "gherkin/INVALID_TAG",
                        warning ? DiagnosticReport.Severity.WARNING : DiagnosticReport.Severity.ERROR,
                        violation.message(), new DiagnosticReport.Location(file.uri().toASCIIString(), region),
                        Map.of(), List.of()));
            }
            if (!clean) {
                return new FileResult(false, fileErrors, fileWarnings, fileDiags);
            }
        }
        boolean clean = true;
        TreeBuilder.Built built = builder.build(file.path(), file.uri(), features, fromText);
        for (BuildProblem problem : built.problems()) {
            if (problem.kind() == BuildProblem.Kind.WARNING) {
                fileWarnings.add(problem.toString());
            } else {
                fileErrors.add(problem.toString());
                clean = false;
            }
            DiagnosticReport.Region region = problem.line() > 0
                    ? new DiagnosticReport.Region(problem.line(), Math.max(1, problem.column()),
                            problem.line(), Math.max(1, problem.column()))
                    : null;
            DiagnosticReport.Location location = new DiagnosticReport.Location(file.uri().toASCIIString(), region);
            fileDiags.add(new DiagnosticReport.Diagnostic(problem.code(),
                    problem.kind() == BuildProblem.Kind.WARNING
                            ? DiagnosticReport.Severity.WARNING : DiagnosticReport.Severity.ERROR,
                    problem.message(), location, problem.arguments(), List.of(), problem.lists()));
        }
        return new FileResult(clean, fileErrors, fileWarnings, fileDiags);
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

    /**
     * Reads resources from the class path the indexer is given. What it cannot read it reports as a warning, once
     * per entry or file: a class or dialect there is then not seen.
     */
    private static final class ClasspathLookup implements AutoCloseable {
        private final List<Path> dirs = new ArrayList<>();
        private final List<Path> jarPaths = new ArrayList<>();
        private final Map<Path, @Nullable JarFile> openJars = new HashMap<>();
        private final List<String> warnings;
        private final Set<String> reported = new HashSet<>();

        ClasspathLookup(List<Path> classpath, List<String> warnings) {
            this.warnings = warnings;
            for (Path entry : classpath) {
                if (Files.isDirectory(entry)) {
                    dirs.add(entry);
                } else if (Files.isRegularFile(entry) && entry.getFileName().toString().endsWith(".jar")) {
                    jarPaths.add(entry);
                }
            }
        }

        @Nullable InputStream open(String resourcePath) {
            for (Path dir : dirs) {
                Path file = dir.resolve(resourcePath);
                if (Files.isRegularFile(file)) {
                    try {
                        return Files.newInputStream(file);
                    } catch (IOException e) {
                        unreadable(file, e);
                        return null;
                    }
                }
            }
            for (Path jarPath : jarPaths) {
                @SuppressWarnings("resource") // cached in openJars and closed by close()
                JarFile jar = openJar(jarPath);
                if (jar == null) {
                    continue;
                }
                JarEntry je = jar.getJarEntry(resourcePath);
                if (je != null) {
                    try (InputStream in = jar.getInputStream(je)) {
                        return new ByteArrayInputStream(in.readAllBytes());
                    } catch (IOException e) {
                        unreadable(jarPath.resolve(resourcePath), e);
                        return null;
                    }
                }
            }
            return PickleFlowIndexer.class.getClassLoader().getResourceAsStream(resourcePath);
        }

        /** Whether a class path entry holds the resource, not counting the indexer's own class loader. */
        boolean has(String resourcePath) {
            for (Path dir : dirs) {
                if (Files.isRegularFile(dir.resolve(resourcePath))) {
                    return true;
                }
            }
            for (Path jarPath : jarPaths) {
                @SuppressWarnings("resource") // cached in openJars and closed by close()
                JarFile jar = openJar(jarPath);
                if (jar != null && jar.getJarEntry(resourcePath) != null) {
                    return true;
                }
            }
            return false;
        }

        private @Nullable JarFile openJar(Path path) {
            if (openJars.containsKey(path)) {
                return openJars.get(path);
            }
            JarFile jar = null;
            try {
                jar = new JarFile(path.toFile());
            } catch (IOException e) {
                unreadable(path, e);
            }
            openJars.put(path, jar);
            return jar;
        }

        private void unreadable(Path what, IOException cause) {
            synchronized (warnings) {
                if (reported.add(what.toString())) {
                    warnings.add("cannot read " + what + ": "
                            + Objects.requireNonNullElse(cause.getMessage(), cause.getClass().getSimpleName())
                            + ". What it declares is not seen");
                }
            }
        }

        @Override
        public void close() {
            for (JarFile jar : openJars.values()) {
                if (jar != null) {
                    try {
                        jar.close();
                    } catch (IOException ignored) {
                        // best effort
                    }
                }
            }
            openJars.clear();
        }
    }

    private static GherkinVocabulary buildVocabulary(JandexGlueReader.Glue glue, GherkinDialects dialects,
                                                     GherkinVocabulary.@Nullable Origin origin,
                                                     BytecodeSourcePositions positions) {
        Map<String, TagType> tags = new LinkedHashMap<>();
        for (JandexGlueReader.TagDeclaration tag : glue.tags()) {
            TagType type = tag.type();
            if (type.source() == null) {
                type = type.withSource(positions.forClass(tag.info().name()));
            }
            tags.putIfAbsent(type.id(), type);
        }
        Map<String, StepType> steps = new LinkedHashMap<>();
        for (JandexGlueReader.GlueStep step : glue.steps()) {
            StepType type = step.stepType();
            if (type.source() == null) {
                type = type.withSource(positions.forMethod(step.owner().name(), step.method()));
            }
            steps.putIfAbsent(type.id(), type);
        }
        GherkinVocabulary.Builder builder = GherkinVocabulary.builder()
                .dialects(dialects)
                .tagTypes(tags.values())
                .stepTypes(steps.values());
        Map<JandexGlueReader.Converter, Set<String>> served = servedByConverter(glue.steps());
        Set<String> docStringTypes = new LinkedHashSet<>();
        List<GherkinVocabulary.Converter> converters = new ArrayList<>();
        for (JandexGlueReader.Converter converter : glue.converters()) {
            ParameterTypeSchema pt = converter.parameterType();
            if (converter.kind() == JandexGlueReader.ConverterKind.PARAMETER_TYPE && pt != null) {
                if (pt.source() == null) {
                    pt = pt.withSource(positions.forMethod(converter.owner().name(), converter.method()));
                }
                builder.parameterType(pt);
                continue;
            }
            GherkinVocabulary.Converter.Kind kind = switch (converter.kind()) {
                case DOC_STRING_TYPE -> GherkinVocabulary.Converter.Kind.DOC_STRING;
                case DATA_TABLE_TYPE -> GherkinVocabulary.Converter.Kind.DATA_TABLE;
                case DEFAULT, PARAMETER_TYPE -> GherkinVocabulary.Converter.Kind.DEFAULT;
            };
            if (converter.kind() == JandexGlueReader.ConverterKind.DOC_STRING_TYPE) {
                docStringTypes.addAll(converter.contentTypes());
            }
            converters.add(new GherkinVocabulary.Converter(kind, String.join(",", converter.contentTypes()),
                    JandexAnnotationModel.simpleType(converter.type()),
                    List.copyOf(served.getOrDefault(converter, Set.of())),
                    positions.forMethod(converter.owner().name(), converter.method())));
        }
        return builder.docStringTypes(docStringTypes).converters(converters).origin(origin).build();
    }

    private static Map<JandexGlueReader.Converter, Set<String>> servedByConverter(
            List<JandexGlueReader.GlueStep> steps) {
        Map<JandexGlueReader.Converter, Set<String>> served = new HashMap<>();
        for (JandexGlueReader.GlueStep step : steps) {
            String id = step.stepType().id();
            for (JandexGlueReader.Conversion conv : step.conversions()) {
                JandexGlueReader.Converter through = switch (conv) {
                    case JandexGlueReader.Conversion.Converted c -> c.converter();
                    case JandexGlueReader.Conversion.Defaulted d -> d.converter();
                    default -> null;
                };
                if (through != null) {
                    served.computeIfAbsent(through, k -> new LinkedHashSet<>()).add(id);
                }
            }
            JandexGlueReader.TableConversion table = step.table();
            if (table != null) {
                if (table.converter() != null) {
                    served.computeIfAbsent(table.converter(), k -> new LinkedHashSet<>()).add(id);
                }
                if (table.defaultConverter() != null) {
                    served.computeIfAbsent(table.defaultConverter(), k -> new LinkedHashSet<>()).add(id);
                }
            }
            JandexGlueReader.DocConversion doc = step.docString();
            if (doc != null) {
                for (JandexGlueReader.Converter c : doc.converters()) {
                    served.computeIfAbsent(c, k -> new LinkedHashSet<>()).add(id);
                }
                if (doc.defaultConverter() != null) {
                    served.computeIfAbsent(doc.defaultConverter(), k -> new LinkedHashSet<>()).add(id);
                }
            }
        }
        return served;
    }

    private static Bindings buildBindings(JandexGlueReader.Glue glue, String fingerprint,
                                          List<FeatureFinder.FeatureFile> files,
                                          BytecodeSourcePositions positions) {
        Map<String, Set<String>> dirs = new TreeMap<>();
        for (FeatureFinder.FeatureFile file : files) {
            String normalized = file.path().replace('\\', '/');
            int slash = normalized.lastIndexOf('/');
            dirs.computeIfAbsent(FeaturePaths.packageOf(normalized), k -> new TreeSet<>())
                    .add(slash < 0 ? "" : normalized.substring(0, slash));
        }
        Set<String> ids = new HashSet<>();
        List<Bindings.Binding> list = new ArrayList<>();
        for (JandexGlueReader.GlueAround around : glue.arounds()) {
            list.add(Bindings.Binding.of(Bindings.Kind.AROUND,
                            uniqueId(ids, around.owner().name() + "#" + around.method().name()))
                    .withScope(around.scope(), around.phase().name().toLowerCase(Locale.ROOT))
                    .withWhere(where(around.filter()))
                    .withOrder(around.order())
                    .withFeatureDirectories(dirsFor(around.reach(), dirs))
                    .withSource(positions.bindingSource(around.owner().name(), around.method())));
        }
        for (JandexGlueReader.GlueObserver observer : glue.observers()) {
            list.add(Bindings.Binding.of(Bindings.Kind.OBSERVER,
                            uniqueId(ids, observer.owner().name() + "#" + observer.method().name()))
                    .withObserves(JandexAnnotationModel.simpleType(observer.event()))
                    .withOrder(observer.order())
                    .withFeatureDirectories(dirsFor(observer.reach(), dirs))
                    .withSource(positions.bindingSource(observer.owner().name(), observer.method())));
        }
        for (JandexGlueReader.TagDeclaration tag : glue.tags()) {
            String name = tag.type().name();
            Bindings.Source tagSource = positions.bindingSource(tag.info().name(), null);
            if (tag.policy() != null) {
                list.add(Bindings.Binding.of(Bindings.Kind.POLICY,
                                uniqueId(ids, name + ":" + tag.policy().middleware().name()))
                        .withTag(name).withWhere(where(tag.policy().filter())).withOrder(tag.policy().order())
                        .withSource(positions.bindingSource(tag.policy().middleware().name(), null)));
            }
            for (JandexGlueReader.Configurer cfg : tag.configurers()) {
                list.add(Bindings.Binding.of(Bindings.Kind.CONFIGURER,
                                uniqueId(ids, name + ":" + cfg.implementation().name()))
                        .withTag(name).withWhere(where(cfg.filter())).withOrder(cfg.order())
                        .withSource(positions.bindingSource(cfg.implementation().name(), null)));
            }
            if (tag.resource() != null) {
                list.add(Bindings.Binding.of(Bindings.Kind.LOCK, uniqueId(ids, name + ":lock"))
                        .withTag(name)
                        .withResource(tag.resource().name(), tag.resource().access().name().toLowerCase(Locale.ROOT), 0)
                        .withAccessAttribute(tag.resource().accessAttribute())
                        .withSource(tagSource));
            }
            if (tag.pool() != null) {
                list.add(Bindings.Binding.of(Bindings.Kind.POOL, uniqueId(ids, name + ":pool"))
                        .withTag(name).withResource(tag.pool().name(), "", tag.pool().size())
                        .withSource(tagSource));
            }
        }
        for (JandexGlueReader.Configurer cfg : glue.configurers()) {
            list.add(Bindings.Binding.of(Bindings.Kind.CONFIGURER, uniqueId(ids, cfg.implementation().name().toString()))
                    .withTag("").withWhere(where(cfg.filter())).withOrder(cfg.order())
                    .withSource(positions.bindingSource(cfg.implementation().name(), null)));
        }
        return new Bindings(PRODUCER, fingerprint, list);
    }

    private static List<String> dirsFor(JandexGlueReader.Reach reach, Map<String, Set<String>> dirs) {
        if (!reach.visibility().equals("PACKAGE")) {
            return List.of();
        }
        Set<String> found = dirs.get(reach.packageName());
        return found != null ? List.copyOf(found) : List.of(reach.packageName().replace('.', '/'));
    }

    private static String uniqueId(Set<String> ids, String base) {
        String id = base;
        for (int i = 2; !ids.add(id); i++) {
            id = base + "#" + i;
        }
        return id;
    }

    private static String where(GlueFilter filter) {
        List<String> parts = new ArrayList<>();
        for (String query : filter.queries()) {
            String p = QueryText.parenthesize(query);
            if (!p.isEmpty()) {
                parts.add(p);
            }
        }
        for (GlueFilter.TagCondition c : filter.conditions()) {
            parts.add(QueryText.tagQuery(c.type(), c.attributes()));
        }
        return parts.isEmpty() ? "" : QueryText.andAll(parts);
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

    private static List<StepDefinition> validationSteps(List<JandexGlueReader.GlueStep> steps) {
        return steps.stream()
                .map(s -> new StepDefinition(s.stepType(), s.filter(), s.reach().featurePackage(),
                        s.docStringTypes(), NO_STEP, List.of()))
                .toList();
    }

    private static List<ParameterTypeDefinition> parameterTypes(JandexGlueReader.Glue glue) {
        List<ParameterTypeDefinition> list = new ArrayList<>();
        for (JandexGlueReader.Converter c : glue.converters()) {
            if (c.kind() == JandexGlueReader.ConverterKind.PARAMETER_TYPE && c.parameterType() != null) {
                list.add(new ParameterTypeDefinition(c.parameterType(), c.reach().featurePackage()));
            }
        }
        return list;
    }

    private static List<AroundDefinition> validationArounds(JandexGlueReader.Glue glue) {
        return glue.arounds().stream()
                .map(a -> new AroundDefinition(a.displayName(), a.scope(), a.order(), a.filter(),
                        a.reach().featurePackage(), NO_MIDDLEWARE, List.of()))
                .toList();
    }

    private static List<TagDefinition> validationTags(List<JandexGlueReader.TagDeclaration> tags) {
        return tags.stream()
                .map(tag -> new TagDefinition(tag.type(), tag.resource(), tag.pool(),
                        tag.policy() == null ? null : new TagDefinition.Policy(tag.policy().order(),
                                tag.policy().filter(), written -> {
                                    TagValues.values(tag.type(), written);
                                    return NO_MIDDLEWARE;
                                }),
                        tag.configurers().stream()
                                .map(cfg -> new TagDefinition.ConfigurerBinding(cfg.order(), cfg.filter(), written -> {
                                    TagValues.values(tag.type(), written);
                                    return execution -> { };
                                }))
                                .toList()))
                .toList();
    }

    private static void writeDiagnosticsAndCatalogs(GeneratedOutput output, String fingerprint,
                                                    List<DiagnosticReport.Diagnostic> diagnostics,
                                                    List<BytecodeGlueSource> sources) {
        writeJson(output.file(DIAGNOSTICS),
                DiagnosticReports.write(new DiagnosticReport(PRODUCER, fingerprint, diagnostics)));
        List<CodeCatalog> catalogs = new ArrayList<>(List.of(JvmProblem.catalog(), InterchangeDiagnostics.catalog()));
        for (BytecodeGlueSource source : sources) {
            CodeCatalog catalog = source.problemCodes();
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

    private static void writeText(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    private static List<BytecodeGlueSource> loadGlueSources() {
        return ServiceLoader.load(BytecodeGlueSource.class, PickleFlowIndexer.class.getClassLoader())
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
