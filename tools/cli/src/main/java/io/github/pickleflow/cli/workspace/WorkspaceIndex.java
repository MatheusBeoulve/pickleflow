package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.results.RunResults;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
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
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Consumer;

/**
 * Live language-agnostic workspace index merging {@code vocabulary.json} manifests into a single
 * {@link GherkinVocabulary} and {@link GherkinLanguage}.
 */
public final class WorkspaceIndex {

    private static final Set<String> IGNORED_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".intellijPlatform", "node_modules", ".venv", "venv", "__pycache__");
    private static final Set<String> BUILD_IGNORED_FEATURE_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".intellijPlatform", "node_modules", ".venv", "venv", "__pycache__",
            "build", "target", "out");

    /**
     * Immutable point-in-time view of the workspace vocabulary and language configuration.
     *
     * @param vocabulary        merged vocabulary
     * @param languages         the configured Gherkin language of each feature file
     * @param problems          vocabulary reading problems
     * @param vocabularySources discovered or configured vocabulary JSON files
     */
    public record Snapshot(
            GherkinVocabulary vocabulary,
            FeatureLanguages languages,
            List<VocabularyProblem> problems,
            List<Path> vocabularySources,
            List<ProducerReport> reports,
            List<CodeCatalog> catalogs,
            List<ProducerBindings> bindings
    ) {

        /**
         * Defensively copies lists.
         */
        public Snapshot {
            Objects.requireNonNull(vocabulary, "vocabulary");
            Objects.requireNonNull(languages, "languages");
            problems = List.copyOf(problems);
            vocabularySources = List.copyOf(vocabularySources);
            reports = List.copyOf(reports);
            catalogs = List.copyOf(catalogs);
            bindings = List.copyOf(bindings);
        }

        /**
         * The language of a text whose file is not known: the step definitions and parameter types limited to some
         * feature directories apply, as for a file whose place is not known. Its dialects and tag types are every
         * file's.
         *
         * @return the configured Gherkin language
         */
        public GherkinLanguage language() {
            return languages.anywhere();
        }

        /**
         * @param path a feature file, relative to the workspace ({@link WorkspaceIndex#relativize}); {@code null}
         *             when not known
         * @return the configured Gherkin language it is read with: the step definitions and parameter types that
         *         apply to its directory
         */
        public GherkinLanguage language(@Nullable String path) {
            return languages.of(path);
        }

        /**
         * @param document a bindings document
         * @param path     a feature file, relative to the workspace; {@code null} when not known
         * @return whether its bindings may apply to the file: it is under the feature roots of the vocabulary they were
         *         exported with, or that vocabulary names none, or no vocabulary's roots hold the file
         */
        public boolean applies(ProducerBindings document, @Nullable String path) {
            return languages.applies(document.featureRoots(), path);
        }

        /**
         * @param code a code, as {@code owner/NAME}
         * @return what it means, from its owner's catalog
         */
        public Optional<CodeCatalog.Code> code(String code) {
            int slash = code.indexOf('/');
            if (slash < 0) {
                return Optional.empty();
            }
            String owner = code.substring(0, slash);
            String name = code.substring(slash + 1);
            return catalogs.stream().filter(catalog -> catalog.owner().equals(owner))
                    .flatMap(catalog -> catalog.code(name).stream()).findFirst();
        }
    }

    /**
     * Outcome of running a configured vocabulary producer command.
     *
     * @param name     producer name
     * @param exitCode process exit code
     * @param output   combined stdout/stderr output
     */
    public record ProducerResult(String name, int exitCode, String output) {

        /**
         * Validates fields.
         */
        public ProducerResult {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(output, "output");
        }
    }

    /**
     * Outcome of running a configured test runner command.
     *
     * @param runner   runner name from {@code pickleflow.json}
     * @param command  expanded shell command executed
     * @param exitCode process exit code
     * @param output   combined stdout/stderr output
     * @param results  the results the runner wrote, its scenarios' places relative to the workspace root as the CLI's
     *                 replies are; {@code null} when it wrote none
     */
    public record RunnerResult(String runner, String command, int exitCode, String output,
                               RunResults.@Nullable Reading results) {

        /**
         * Validates fields.
         */
        public RunnerResult {
            Objects.requireNonNull(runner, "runner");
            Objects.requireNonNull(command, "command");
            Objects.requireNonNull(output, "output");
        }

        /**
         * A result with no results file.
         *
         * @param runner   runner name
         * @param command  expanded shell command executed
         * @param exitCode process exit code
         * @param output   combined stdout/stderr output
         */
        public RunnerResult(String runner, String command, int exitCode, String output) {
            this(runner, command, exitCode, output, null);
        }
    }

    /**
     * Whether the loaded vocabularies are older than what their producers read: from file times alone, with no
     * knowledge of what the files hold.
     *
     * @param status    {@code STALE} when a file a producer watches changed after the oldest vocabulary was written,
     *                  {@code FRESH} when none did, {@code UNKNOWN} when no producer watches files or no vocabulary
     *                  file is loaded
     * @param writtenAt when the oldest loaded vocabulary file was written; {@code null} when none is loaded
     * @param changed   the watched files changed since, newest first, at most {@value #MAX_CHANGED}
     * @param producers the producers watching a changed file, whose refresh would bring the vocabulary up to date
     */
    public record Freshness(Status status, @Nullable Instant writtenAt, List<String> changed, List<String> producers) {

        /** The most changed files named. */
        public static final int MAX_CHANGED = 5;

        /** How fresh the vocabulary is. */
        public enum Status {
            /** No watched file changed since it was written. */
            FRESH,
            /** A watched file changed since it was written. */
            STALE,
            /** Not known: no producer watches files, or no vocabulary file is loaded. */
            UNKNOWN
        }

        /**
         * Validates fields.
         */
        public Freshness {
            Objects.requireNonNull(status, "status");
            changed = List.copyOf(changed);
            producers = List.copyOf(producers);
        }
    }

    /** How long a freshness found by walking the workspace is given again, unless something says it changed. */
    static final Duration FRESHNESS_REUSED_FOR = Duration.ofSeconds(3);

    /** A freshness found, the vocabulary time and the changes seen it was found at, and when. */
    private record FoundFreshness(Freshness freshness, @Nullable Instant writtenAt, long changes, long foundAt) {}

    /**
     * How fresh the loaded vocabularies are, by the times of the files their producers watch. Finding it walks the
     * workspace, so what was found is given again for {@link #FRESHNESS_REUSED_FOR}, as calls come in bursts, unless a
     * vocabulary file was written since, the index was marked dirty, or a file was {@link #fileChanged changed}.
     *
     * @return the freshness
     */
    public Freshness freshness() {
        List<Path> vocabularies = snapshot().vocabularySources();
        Instant writtenAt = oldestWrite(vocabularies);
        long seen = changes.get();
        FoundFreshness found = foundFreshness;
        long now = clock.getAsLong();
        if (found != null && Objects.equals(found.writtenAt(), writtenAt) && found.changes() == seen
                && now - found.foundAt() < FRESHNESS_REUSED_FOR.toNanos()) {
            return found.freshness();
        }
        Freshness freshness = findFreshness(writtenAt);
        foundFreshness = new FoundFreshness(freshness, writtenAt, seen, now);
        return freshness;
    }

    /**
     * Tells the index a workspace file was created, changed or deleted, so that what it found from file times is
     * found again.
     *
     * @param file the file
     */
    public void fileChanged(Path file) {
        changes.incrementAndGet();
    }

    private static @Nullable Instant oldestWrite(List<Path> vocabularies) {
        Instant writtenAt = null;
        for (Path file : vocabularies) {
            try {
                Instant time = Files.getLastModifiedTime(file).toInstant();
                writtenAt = writtenAt == null || time.isBefore(writtenAt) ? time : writtenAt;
            } catch (IOException e) {
                // a vocabulary gone since it was read: told of by the next refresh
            }
        }
        return writtenAt;
    }

    private Freshness findFreshness(@Nullable Instant writtenAt) {
        Map<ProducerConfig, List<PathMatcher>> watching = new LinkedHashMap<>();
        for (ProducerConfig producer : config.producers()) {
            if (!producer.watch().isEmpty()) {
                watching.put(producer, compileGlobs(producer.watch()));
            }
        }
        if (writtenAt == null || watching.isEmpty()) {
            return new Freshness(Freshness.Status.UNKNOWN, writtenAt, List.of(), List.of());
        }
        Map<String, Instant> changed = new HashMap<>();
        Set<String> producers = new LinkedHashSet<>();
        Path root = config.workspaceRoot();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && IGNORED_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    Instant time = attrs.lastModifiedTime().toInstant();
                    if (!attrs.isRegularFile() || !time.isAfter(writtenAt)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String relative = relativize(file);
                    watching.forEach((producer, matchers) -> {
                        if (matchesAnyGlob(matchers, relative)) {
                            changed.put(relative, time);
                            producers.add(producer.name());
                        }
                    });
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Failed scanning " + root + " for changed files", e);
        }
        List<String> newest = changed.entrySet().stream()
                .sorted(Map.Entry.<String, Instant>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(Freshness.MAX_CHANGED).map(Map.Entry::getKey).toList();
        return new Freshness(changed.isEmpty() ? Freshness.Status.FRESH : Freshness.Status.STALE, writtenAt, newest,
                List.copyOf(producers));
    }

    /** The environment variable naming the file a runner writes its results to. */
    public static final String RESULTS_ENVIRONMENT = "PICKLEFLOW_RESULTS";

    private final WorkspaceConfig config;
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    /** How many changes were told of, which outdate what was found from file times. */
    private final AtomicLong changes = new AtomicLong();
    /** A monotonic clock, in nanoseconds. */
    private final LongSupplier clock;
    private volatile @Nullable FoundFreshness foundFreshness;
    private final Object refreshLock = new Object();
    private volatile @Nullable Snapshot current;

    /**
     * Creates a workspace index for {@code config}.
     *
     * @param config workspace configuration
     */
    public WorkspaceIndex(WorkspaceConfig config) {
        this(config, System::nanoTime);
    }

    /**
     * Creates a workspace index for {@code config} that tells time by {@code clock}.
     *
     * @param config workspace configuration
     * @param clock  a monotonic clock, in nanoseconds, such as {@link System#nanoTime}
     */
    WorkspaceIndex(WorkspaceConfig config, LongSupplier clock) {
        this.config = Objects.requireNonNull(config, "config");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @return workspace configuration
     */
    public WorkspaceConfig config() {
        return config;
    }

    /**
     * Marks the index dirty so the next read refreshes from disk.
     */
    public void markDirty() {
        dirty.set(true);
        changes.incrementAndGet();
    }

    /**
     * Returns the current snapshot, refreshing first if marked dirty or never built.
     *
     * @return current snapshot
     */
    public Snapshot snapshot() {
        Snapshot snap = this.current;
        if (dirty.get() || snap == null) {
            return refresh();
        }
        return snap;
    }

    /**
     * Rebuilds the workspace snapshot from vocabulary manifests on disk.
     *
     * @return refreshed snapshot
     */
    public Snapshot refresh() {
        synchronized (refreshLock) {
            dirty.set(false);
            try {
                List<Path> vocabFiles = discoverVocabularyFiles();
                List<FeatureLanguages.Placed> loaded = new ArrayList<>();
                List<VocabularyProblem> problems = new ArrayList<>();

                for (Path file : vocabFiles) {
                    readVocabularyFile(file, config.workspaceRoot(), loaded, problems);
                }

                Set<String> fingerprints = new HashSet<>();
                Map<String, List<Path>> featureRoots = new HashMap<>();
                for (FeatureLanguages.Placed placed : loaded) {
                    GherkinVocabulary.Origin origin = placed.vocabulary().origin();
                    if (origin != null) {
                        fingerprints.add(origin.fingerprint());
                        featureRoots.putIfAbsent(origin.fingerprint(), placed.featureRoots());
                    }
                }
                List<ProducerReport> reports = new ArrayList<>();
                for (Path file : discoverReportFiles()) {
                    reports.add(readReport(file, config.workspaceRoot(), fingerprints));
                }
                FeatureLanguages languages = buildLanguages(loaded);
                List<ProducerBindings> bindings = new ArrayList<>();
                for (Path file : discover(config.bindings(), "bindings.json", false)) {
                    bindings.add(readBindings(file, config.workspaceRoot(), fingerprints, featureRoots));
                }
                Snapshot snapshot = new Snapshot(languages.everything(), languages, problems, vocabFiles, reports,
                        catalogs(problems), bindings);
                this.current = snapshot;
                return snapshot;
            } catch (RuntimeException | Error e) {
                dirty.set(true);
                throw e;
            }
        }
    }

    private FeatureLanguages buildLanguages(List<FeatureLanguages.Placed> loaded) {
        boolean strictTags = config.strictTags();
        return new FeatureLanguages(config.workspaceRoot(), loaded,
                WorkspaceIndex::mergeVocabularies, vocabulary -> {
            GherkinLanguage.Builder languageBuilder = GherkinLanguage.builder().vocabulary(vocabulary);
            if (strictTags) {
                languageBuilder.strictTags(false);
            }
            return languageBuilder.build();
        });
    }

    /**
     * Executes configured vocabulary producers (or the named producer) and refreshes the index.
     *
     * @param producerName optional producer name filter, or {@code null} to run all configured producers
     * @param err          diagnostic writer for process output
     * @return execution results in declaration order
     */
    public List<ProducerResult> runProducers(@Nullable String producerName, PrintWriter err) {
        Objects.requireNonNull(err, "err");
        List<ProducerConfig> selected = selectProducers(producerName);
        List<ProducerResult> results = new ArrayList<>(selected.size());
        for (ProducerConfig producer : selected) {
            results.add(executeProducer(producer, err));
        }
        markDirty();
        refresh();
        return List.copyOf(results);
    }

    /**
     * Executes a configured runner command template from {@code pickleflow.json}.
     *
     * <p>The {@code {query}}, {@code {path}} and {@code {results}} placeholders are replaced with shell-quoted values,
     * so a command template should not add its own quotes around them. {@code {results}}, and the
     * {@value #RESULTS_ENVIRONMENT} environment variable the command runs with, name a file for the runner to write
     * its results to, as newline-delimited JSON in the interchange format; the CLI reads it after the run.</p>
     *
     * @param runnerName optional runner name (defaults to {@code "default"} or sole configured runner)
     * @param query      optional PickleFlow Query Language expression
     * @param path       optional feature path relative to the workspace
     * @return execution result
     */
    public RunnerResult runScenarios(@Nullable String runnerName, @Nullable String query, @Nullable String path) {
        Map.Entry<String, String> selected = selectRunner(runnerName);
        String resolvedQuery = "";
        if (query != null && !query.isBlank()) {
            Queries.parse(query.trim());
            resolvedQuery = query.trim();
        }
        String resolvedPath = "";
            if (path != null && !path.isBlank()) {
                Path target = resolveWorkspacePath(path.trim());
                resolvedPath = relativize(target);
            }
        boolean windows = isWindows();
        Path resultsFile;
        try {
            Path directory = Files.createTempDirectory("pickleflow-run-");
            resultsFile = directory.resolve("results.ndjson");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed creating a file for the run's results", e);
        }
        try {
            String command = substituteRunnerPlaceholders(selected.getValue(),
                    quoteForShell(resolvedQuery, windows),
                    quoteForShell(resolvedPath, windows),
                    quoteForShell(resultsFile.toString(), windows));
            CommandResult result = runShellCommand("runner '" + selected.getKey() + "'", command,
                    Map.of(RESULTS_ENVIRONMENT, resultsFile.toString()));
            return new RunnerResult(selected.getKey(), command, result.exitCode(), result.output(),
                    readResults(resultsFile));
        } finally {
            try {
                Files.deleteIfExists(resultsFile);
                Files.deleteIfExists(resultsFile.getParent());
            } catch (IOException e) {
                // a temporary file left behind
            }
        }
    }

    /**
     * The results the runner wrote to {@code file}, each scenario's and failure's place rebased as the CLI names
     * places; a place on the class path is the feature file of the workspace it names, when one alone does.
     */
    private RunResults.@Nullable Reading readResults(Path file) {
        List<String> lines;
        try {
            if (!Files.isRegularFile(file)) {
                return null;
            }
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed reading the run's results", e);
        }
        List<@Nullable Object> parsed = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            Object data;
            try {
                data = JsonCodec.parse(line);
            } catch (RuntimeException e) {
                data = null;
            }
            parsed.add(data);
        }
        if (parsed.isEmpty()) {
            return null;
        }
        RunResults.Reading reading = RunResults.read(parsed);
        URI base = file.toAbsolutePath().normalize().toUri();
        Path root = config.workspaceRoot();
        List<RunResults.Scenario> scenarios = new ArrayList<>();
        for (RunResults.Scenario scenario : reading.scenarios()) {
            scenarios.add(new RunResults.Scenario(scenario.id(), scenario.name(), scenario.feature(),
                    resultUri(scenario.uri(), base, root), scenario.line(), scenario.tags(), scenario.status(),
                    scenario.durationMs(), scenario.failure(), scenario.attempts(), scenario.steps()));
        }
        List<Map<?, ?>> failures = new ArrayList<>();
        for (Map<?, ?> failure : reading.failures()) {
            Map<Object, @Nullable Object> copy = new LinkedHashMap<>(failure);
            if (failure.get("uri") instanceof String uri) {
                copy.put("uri", resultUri(uri, base, root));
            }
            failures.add(copy);
        }
        return new RunResults.Reading(reading.producer(), scenarios, failures, reading.finished(), reading.problems());
    }

    private String resultUri(String uri, URI base, Path root) {
        if (uri.isEmpty()) {
            return uri;
        }
        try {
            if (uri.startsWith("classpath:")) {
                String resource = uri.substring("classpath:".length()).replaceFirst("^/+", "");
                List<String> matches = discoverFeatureFiles((String) null).stream().map(this::relativize)
                        .filter(path -> path.equals(resource) || path.endsWith("/" + resource)).toList();
                return matches.size() == 1 ? InterchangeDiagnostics.uri(matches.getFirst()) : uri;
            }
            return rebased(uri, base, root);
        } catch (IllegalArgumentException e) {
            return uri;
        }
    }

    /**
     * Discovers {@code .feature} files under {@code scopePath} (or configured feature globs / workspace root when
     * {@code null}).
     *
     * @param scopePath optional relative or absolute file/directory scope inside the workspace
     * @return sorted list of feature file paths
     */
    public List<Path> discoverFeatureFiles(@Nullable String scopePath) {
        if (scopePath != null && !scopePath.isBlank()) {
            return discoverFeatureFiles(List.of(scopePath));
        }
        return discoverFeatureFiles((List<String>) null);
    }

    /**
     * Discovers {@code .feature} files matching {@code explicitPaths}, or {@link WorkspaceConfig#features()}, or the
     * workspace root when both are empty.
     *
     * @param explicitPaths optional explicit file or directory paths inside the workspace
     * @return sorted list of feature file paths
     */
    public List<Path> discoverFeatureFiles(@Nullable List<String> explicitPaths) {
        if (explicitPaths != null && !explicitPaths.isEmpty()) {
            Set<Path> found = new LinkedHashSet<>();
            for (String item : explicitPaths) {
                Path resolved = resolveWorkspacePath(item);
                if (!Files.exists(resolved)) {
                    throw new IllegalArgumentException("Path does not exist: " + item);
                }
                if (Files.isRegularFile(resolved)) {
                    if (!resolved.getFileName().toString().endsWith(".feature")) {
                        throw new IllegalArgumentException("Not a .feature file: " + item);
                    }
                    found.add(resolved);
                } else {
                    collectFeatureTree(resolved, found, BUILD_IGNORED_FEATURE_DIRS);
                }
            }
            return sortedList(found);
        }
        if (!config.features().isEmpty()) {
            Set<Path> found = new LinkedHashSet<>();
            resolveConfiguredFeatureEntries(found);
            return sortedList(found);
        }
        Set<Path> found = new LinkedHashSet<>();
        collectFeatureTree(config.workspaceRoot(), found, BUILD_IGNORED_FEATURE_DIRS);
        return sortedList(found);
    }

    /**
     * Resolves {@code pathText} inside {@link WorkspaceConfig#workspaceRoot()} and rejects directory traversal outside
     * the workspace, including traversal through symbolic links.
     *
     * @param pathText relative or absolute path within the workspace
     * @return normalized absolute path inside the workspace
     */
    public Path resolveWorkspacePath(String pathText) {
        Objects.requireNonNull(pathText, "pathText");
        Path raw = Path.of(pathText);
        Path resolved = (raw.isAbsolute() ? raw : config.workspaceRoot().resolve(raw)).toAbsolutePath().normalize();
        if (!resolved.startsWith(config.workspaceRoot())) {
            throw new IllegalArgumentException("Path escapes workspace root: " + pathText);
        }
        verifyRealPathInsideRoot(resolved, pathText);
        return resolved;
    }

    private void verifyRealPathInsideRoot(Path resolved, String pathText) {
        Path realRoot;
        try {
            realRoot = config.workspaceRoot().toRealPath();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed resolving workspace root " + config.workspaceRoot(), e);
        }
        Path probe = resolved;
        while (probe != null && !Files.exists(probe, LinkOption.NOFOLLOW_LINKS)) {
            probe = probe.getParent();
        }
        if (probe == null) {
            throw new IllegalArgumentException("Path escapes workspace root: " + pathText);
        }
        try {
            if (!probe.toRealPath().startsWith(realRoot)) {
                throw new IllegalArgumentException("Path escapes workspace root: " + pathText);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Path escapes workspace root: " + pathText, e);
        }
    }

    /**
     * Formats {@code path} relative to {@link WorkspaceConfig#workspaceRoot()} using forward slashes.
     *
     * @param path path inside workspace
     * @return relative slash-separated path
     */
    public String relativize(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (normalized.startsWith(config.workspaceRoot())) {
            return config.workspaceRoot().relativize(normalized).toString().replace('\\', '/');
        }
        return normalized.toString().replace('\\', '/');
    }

    /**
     * Compiles a {@link PathMatcher} list where {@code ** /} matches zero or more directories.
     */
    static List<PathMatcher> compileGlobs(List<String> patterns) {
        Set<String> expanded = new LinkedHashSet<>();
        for (String pattern : patterns) {
            String normalized = pattern.replace('\\', '/').trim();
            if (normalized.isEmpty()) {
                continue;
            }
            expandGlob(normalized, expanded);
        }
        List<PathMatcher> matchers = new ArrayList<>(expanded.size());
        for (String glob : expanded) {
            matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
        }
        return List.copyOf(matchers);
    }

    private static void expandGlob(String pattern, Set<String> sink) {
        if (!sink.add(pattern)) {
            return;
        }
        if (pattern.startsWith("**/")) {
            expandGlob(pattern.substring(3), sink);
        }
        int idx = pattern.indexOf("/**/");
        while (idx >= 0) {
            String collapsed = pattern.substring(0, idx) + "/" + pattern.substring(idx + 4);
            expandGlob(collapsed, sink);
            idx = pattern.indexOf("/**/", idx + 1);
        }
    }

    static boolean matchesAnyGlob(List<PathMatcher> matchers, String relativeSlashPath) {
        if (matchers.isEmpty()) {
            return false;
        }
        Path candidate = Path.of(relativeSlashPath);
        for (PathMatcher matcher : matchers) {
            if (matcher.matches(candidate)) {
                return true;
            }
        }
        return false;
    }

    private List<ProducerConfig> selectProducers(@Nullable String producerName) {
        List<ProducerConfig> all = config.producers();
        if (producerName == null || producerName.isBlank()) {
            return all;
        }
        String wanted = producerName.trim();
        List<ProducerConfig> matched = all.stream()
                .filter(producer -> producer.name().equals(wanted))
                .toList();
        if (matched.isEmpty()) {
            throw new IllegalArgumentException("Unknown producer: " + wanted);
        }
        return matched;
    }

    private Map.Entry<String, String> selectRunner(@Nullable String runnerName) {
        Map<String, String> runners = config.runners();
        if (runners.isEmpty()) {
            throw new IllegalArgumentException(
                    "No runners configured; add a \"runners\" map in pickleflow.json (e.g. "
                            + "{\"default\": \"./gradlew test -Dpickleflow.query={query}\"}).");
        }
        if (runnerName != null && !runnerName.isBlank()) {
            String wanted = runnerName.trim();
            String command = runners.get(wanted);
            if (command == null) {
                throw new IllegalArgumentException(
                        "Unknown runner '" + wanted + "'; configured runners: " + String.join(", ", runners.keySet()));
            }
            return Map.entry(wanted, command);
        }
        String defaultCommand = runners.get("default");
        if (defaultCommand != null) {
            return Map.entry("default", defaultCommand);
        }
        if (runners.size() == 1) {
            return runners.entrySet().iterator().next();
        }
        throw new IllegalArgumentException(
                "Multiple runners configured (" + String.join(", ", runners.keySet())
                        + "); pass 'runner' or configure a \"default\" runner in pickleflow.json.");
    }

    private ProducerResult executeProducer(ProducerConfig producer, PrintWriter err) {
        CommandResult result = runShellCommand("producer '" + producer.name() + "'", producer.run());
        if (!result.output().isBlank() && result.exitCode() != 0) {
            err.print(result.output());
            err.flush();
        }
        return new ProducerResult(producer.name(), result.exitCode(), result.output());
    }

    private CommandResult runShellCommand(String label, String command) {
        return runShellCommand(label, command, Map.of());
    }

    private CommandResult runShellCommand(String label, String command, Map<String, String> environment) {
        boolean windows = isWindows();
        ProcessBuilder builder = windows
                ? new ProcessBuilder("cmd.exe", "/c", command)
                : new ProcessBuilder("/bin/sh", "-c", command);
        builder.environment().putAll(environment);
        builder.directory(config.workspaceRoot().toFile());
        builder.redirectErrorStream(true);
        Process process = null;
        try {
            process = builder.start();
            process.getOutputStream().close();
            BoundedOutput output = new BoundedOutput(config.maxCommandOutputBytes());
            Process running = process;
            Thread reader = Thread.ofVirtual().name("pickleflow-command-output")
                    .start(() -> copyOutput(running, output));
            boolean finished = process.waitFor(config.commandTimeoutSeconds(), TimeUnit.SECONDS);
            if (!finished) {
                stop(process);
                reader.join(1000);
                throw new IllegalStateException("The " + label + " command timed out after "
                        + config.commandTimeoutSeconds() + " seconds");
            }
            reader.join(5000);
            if (reader.isAlive()) {
                process.getInputStream().close();
                reader.join(1000);
            }
            return new CommandResult(process.exitValue(), output.text());
        } catch (IOException e) {
            if (process != null) {
                stop(process);
            }
            throw new UncheckedIOException("Failed running " + label, e);
        } catch (InterruptedException e) {
            stop(process);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running " + label, e);
        }
    }

    private static void copyOutput(Process process, BoundedOutput output) {
        try (InputStream in = process.getInputStream()) {
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                output.append(chunk, read);
            }
        } catch (IOException ignored) {
            // The stream closes with the process or after a timeout; partial output still stands.
        }
    }

    private static final Pattern RUNNER_PLACEHOLDER = Pattern.compile("\\{(query|path|results)}");

    private static String substituteRunnerPlaceholders(String template, String query, String path, String results) {
        Matcher matcher = RUNNER_PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder(template.length());
        while (matcher.find()) {
            String replacement = switch (matcher.group(1)) {
                case "query" -> query;
                case "path" -> path;
                case "results" -> results;
                default -> matcher.group(0);
            };
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static void stop(Process process) {
        process.destroy();
        try {
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (process.isAlive()) {
            process.destroyForcibly();
        }
    }

    /** Combined command output, keeping at most {@code maxBytes} bytes. */
    private static final class BoundedOutput {

        private final long maxBytes;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private boolean truncated;

        BoundedOutput(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        synchronized void append(byte[] chunk, int length) {
            long room = maxBytes - bytes.size();
            int keep = (int) Math.min(length, Math.max(0, room));
            if (keep > 0) {
                bytes.write(chunk, 0, keep);
            }
            if (keep < length) {
                truncated = true;
            }
        }

        synchronized String text() {
            String text = bytes.toString(StandardCharsets.UTF_8);
            return truncated ? text + "\n... (output truncated at " + maxBytes + " bytes)" : text;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT)
                .contains("win");
    }

    /**
     * Quotes a runner placeholder value for the shell used to execute the command.
     *
     * <p>POSIX shells accept single-quoted strings in which every character is literal; an embedded single quote is
     * written by closing the string, escaping the quote and reopening it. On Windows, values that cmd.exe would
     * expand or treat specially cannot be interpolated safely and are rejected. The rest are double-quoted, with the
     * backslashes they end in doubled: a program splitting its command line as the Microsoft C runtime does reads
     * backslashes before a quote as escaping it, so {@code "C:\work\"} would run into the next argument.</p>
     *
     * @param value   placeholder value
     * @param windows whether the command runs through {@code cmd.exe}
     * @return the value as a single shell word
     */
    static String quoteForShell(String value, boolean windows) {
        if (windows) {
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (ch == '%' || ch == '!' || ch == '"' || ch == '\r' || ch == '\n' || ch == '\0') {
                    throw new IllegalArgumentException(
                            "Runner query/path value cannot be quoted safely for cmd.exe: it must not contain "
                                    + "'%', '!', '\"', or line breaks");
                }
            }
            int trailing = 0;
            while (trailing < value.length() && value.charAt(value.length() - 1 - trailing) == '\\') {
                trailing++;
            }
            return '"' + value + "\\".repeat(trailing) + '"';
        }
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private record CommandResult(int exitCode, String output) {}

    private List<Path> discoverVocabularyFiles() {
        return discover(config.vocabularies(), "vocabulary.json", true);
    }

    /** The producers' diagnostics reports: those configured, else each found where vocabularies are. */
    private List<Path> discoverReportFiles() {
        return discover(config.diagnostics(), "diagnostics.json", false);
    }

    /** The producers' code catalogs: those configured, else each found where vocabularies are. */
    private List<Path> discoverCatalogFiles() {
        return discover(config.catalogs(), "catalogs/", false);
    }

    /**
     * The files {@code configured} names, else those named {@code name} in {@code .pickleflow} and in
     * {@code META-INF/pickleflow} directories, and, for vocabularies, every one in {@code .pickleflow/vocabularies}.
     * A {@code name} ending with {@code /} names a directory there: each JSON file in it.
     */
    private List<Path> discover(List<String> configured, String name, boolean vocabularies) {
        if (!configured.isEmpty()) {
            return resolveConfigured(configured);
        }
        Path root = config.workspaceRoot();
        Set<Path> discovered = new LinkedHashSet<>();
        boolean directory = name.endsWith("/");

        Path primary = root.resolve(".pickleflow/" + name);
        if (!directory && Files.isRegularFile(primary) && !Files.isSymbolicLink(primary)) {
            discovered.add(primary);
        }
        Path vocabDir = directory ? primary : root.resolve(".pickleflow/vocabularies");
        if ((vocabularies || directory) && Files.isDirectory(vocabDir)) {
            try (var stream = Files.list(vocabDir)) {
                stream.filter(path -> Files.isRegularFile(path) && !Files.isSymbolicLink(path))
                        .filter(path -> path.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .forEach(discovered::add);
            } catch (IOException e) {
                throw new UncheckedIOException("Failed listing " + vocabDir, e);
            }
        }

        if (Files.isDirectory(root)) {
            try {
                Files.walkFileTree(root, Set.of(), 8, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        if (!dir.equals(root)) {
                            String name = dir.getFileName().toString();
                            if (IGNORED_DIRS.contains(name) || name.equals("src")) {
                                return FileVisitResult.SKIP_SUBTREE;
                            }
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (attrs.isSymbolicLink()) {
                            return FileVisitResult.CONTINUE;
                        }
                        String normalized = file.toString().replace('\\', '/');
                        String parent = normalized.substring(0, normalized.lastIndexOf('/') + 1);
                        if (directory ? normalized.endsWith(".json") && parent.endsWith("/META-INF/pickleflow/" + name)
                                : normalized.endsWith("/META-INF/pickleflow/" + name)) {
                            discovered.add(file);
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException e) {
                throw new UncheckedIOException("Failed scanning for " + name + " under " + root, e);
            }
        }
        return sortedList(discovered);
    }

    private List<Path> resolveConfigured(List<String> configured) {
        Set<Path> found = new LinkedHashSet<>();
        List<String> globs = new ArrayList<>();
        for (String entry : configured) {
            if (isGlob(entry)) {
                globs.add(entry);
            } else {
                Path candidate = resolveWorkspacePath(entry);
                if (Files.isRegularFile(candidate)) {
                    found.add(candidate);
                }
            }
        }
        if (!globs.isEmpty() && Files.isDirectory(config.workspaceRoot())) {
            List<PathMatcher> matchers = compileGlobs(globs);
            walkWorkspaceFiles(config.workspaceRoot(), IGNORED_DIRS, file -> {
                if (matchesAnyGlob(matchers, relativize(file))) {
                    found.add(file);
                }
            });
        }
        return sortedList(found);
    }

    private void resolveConfiguredFeatureEntries(Set<Path> found) {
        List<String> globs = new ArrayList<>();
        for (String entry : config.features()) {
            if (isGlob(entry)) {
                globs.add(entry);
            } else {
                Path resolved = resolveWorkspacePath(entry);
                if (Files.isRegularFile(resolved)) {
                    found.add(resolved);
                } else if (Files.isDirectory(resolved)) {
                    collectFeatureTree(resolved, found, BUILD_IGNORED_FEATURE_DIRS);
                }
            }
        }
        if (!globs.isEmpty() && Files.isDirectory(config.workspaceRoot())) {
            List<PathMatcher> matchers = compileGlobs(globs);
            walkWorkspaceFiles(config.workspaceRoot(), BUILD_IGNORED_FEATURE_DIRS, file -> {
                if (matchesAnyGlob(matchers, relativize(file))) {
                    found.add(file);
                }
            });
        }
    }

    private static void collectFeatureTree(Path root, Set<Path> found, Set<String> ignoredDirs) {
        walkWorkspaceFiles(root, ignoredDirs, file -> {
            if (file.getFileName().toString().endsWith(".feature")) {
                found.add(file);
            }
        });
    }

    private static void walkWorkspaceFiles(Path root, Set<String> ignoredDirs, Consumer<Path> sink) {
        if (!Files.exists(root)) {
            return;
        }
        if (Files.isRegularFile(root)) {
            sink.accept(root);
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && ignoredDirs.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isSymbolicLink()) {
                        return FileVisitResult.CONTINUE;
                    }
                    sink.accept(file);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Failed scanning files under " + root, e);
        }
    }

    private static boolean isGlob(String text) {
        return text.indexOf('*') >= 0 || text.indexOf('?') >= 0
                || text.indexOf('{') >= 0 || text.indexOf('[') >= 0;
    }

    private static List<Path> sortedList(Set<Path> paths) {
        List<Path> sorted = new ArrayList<>(paths);
        sorted.sort(Comparator.naturalOrder());
        return List.copyOf(sorted);
    }

    private static void readVocabularyFile(Path file, Path workspaceRoot, List<FeatureLanguages.Placed> loaded,
                                           List<VocabularyProblem> problems) {
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Object plain = JsonCodec.parse(text);
            Vocabularies.Reading reading = Vocabularies.read(plain);
            for (VocabularyProblem problem : reading.problems()) {
                problems.add(new VocabularyProblem(problem.code(), file.getFileName() + ":" + problem.path(),
                        problem.message()));
            }
            GherkinVocabulary.Origin origin = reading.vocabulary().origin();
            List<Path> roots = new ArrayList<>();
            URI base = file.toAbsolutePath().normalize().toUri();
            List<String> written = origin == null ? List.of() : origin.featureRoots();
            for (int i = 0; i < written.size(); i++) {
                Path root = featureRoot(base, written.get(i));
                if (root == null) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID,
                            file.getFileName() + ":origin.featureRoots[" + i + "]",
                            "not a directory of this machine: " + written.get(i)));
                } else {
                    roots.add(root);
                }
            }
            if (!written.isEmpty() && roots.isEmpty()) {
                // none can be told: it applies to no feature file rather than to all
                roots.add(file.toAbsolutePath().normalize());
            }
            loaded.add(new FeatureLanguages.Placed(rebased(reading.vocabulary(), file, workspaceRoot), roots));
        } catch (IOException | RuntimeException e) {
            problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                    "Failed reading vocabulary file: " + e.getMessage()));
        }
    }

    /** A feature root written in the vocabulary at {@code base}, or {@code null} when it names no local directory. */
    private static @Nullable Path featureRoot(URI base, String written) {
        try {
            URI resolved = base.resolve(new URI(written));
            return "file".equals(resolved.getScheme()) ? Path.of(resolved).normalize() : null;
        } catch (URISyntaxException | IllegalArgumentException e) {
            // reported by the caller, as naming no directory
            return null;
        }
    }

    /**
     * Gherkin's catalog, which the CLI knows, then each catalog found of another owner; a second catalog of an owner
     * is left out, and one that cannot be read is told of as a vocabulary problem.
     */
    private List<CodeCatalog> catalogs(List<VocabularyProblem> problems) {
        Map<String, CodeCatalog> byOwner = new LinkedHashMap<>();
        CodeCatalog gherkin = InterchangeDiagnostics.catalog();
        byOwner.put(gherkin.owner(), gherkin);
        for (Path file : discoverCatalogFiles()) {
            try {
                CodeCatalog catalog = CodeCatalogs.read(JsonCodec.parse(Files.readString(file, StandardCharsets.UTF_8)));
                byOwner.putIfAbsent(catalog.owner(), catalog);
            } catch (IOException | RuntimeException e) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                        "Failed reading code catalog: " + e.getMessage()));
            }
        }
        return List.copyOf(byOwner.values());
    }

    /**
     * The report read from {@code file}, its places named as the CLI names them; one that cannot be read is told of
     * by its problems, with no diagnostics.
     */
    private static ProducerReport readReport(Path file, Path workspaceRoot, Set<String> fingerprints) {
        try {
            DiagnosticReports.Reading reading = DiagnosticReports.read(
                    JsonCodec.parse(Files.readString(file, StandardCharsets.UTF_8)));
            DiagnosticReport report = reading.report();
            URI base = file.toAbsolutePath().normalize().toUri();
            List<DiagnosticReport.Diagnostic> diagnostics = new ArrayList<>();
            for (DiagnosticReport.Diagnostic diagnostic : report.diagnostics()) {
                DiagnosticReport.Location location = diagnostic.location();
                diagnostics.add(new DiagnosticReport.Diagnostic(diagnostic.code(), diagnostic.severity(),
                        diagnostic.message(), location == null ? null : rebased(location, base, workspaceRoot),
                        diagnostic.arguments(), diagnostic.related().stream()
                        .map(related -> new DiagnosticReport.Related(
                                rebased(related.location(), base, workspaceRoot), related.message()))
                        .toList(), diagnostic.lists()));
            }
            ProducerReport.Freshness freshness = report.fingerprint().isEmpty() ? ProducerReport.Freshness.UNKNOWN
                    : fingerprints.contains(report.fingerprint()) ? ProducerReport.Freshness.CURRENT
                    : ProducerReport.Freshness.STALE;
            return new ProducerReport(file, report.producer(), freshness, diagnostics, reading.problems());
        } catch (IOException | RuntimeException e) {
            return new ProducerReport(file, "", ProducerReport.Freshness.UNKNOWN, List.of(),
                    List.of("cannot be read: " + e.getMessage()));
        }
    }

    /**
     * The bindings read from {@code file}, their sources named as the CLI names places; a document that cannot be read
     * is told of by its problems, with no bindings.
     */
    private static ProducerBindings readBindings(Path file, Path workspaceRoot, Set<String> fingerprints,
                                                 Map<String, List<Path>> featureRoots) {
        try {
            Bindings.Reading reading = Bindings.read(JsonCodec.parse(Files.readString(file, StandardCharsets.UTF_8)));
            Bindings document = reading.bindings();
            URI base = file.toAbsolutePath().normalize().toUri();
            List<Bindings.Binding> bindings = new ArrayList<>();
            for (Bindings.Binding binding : document.bindings()) {
                Bindings.Source source = binding.source();
                bindings.add(source == null ? binding : binding.withSource(new Bindings.Source(
                        rebased(source.uri(), base, workspaceRoot), source.line(), source.column(), source.symbol())));
            }
            ProducerReport.Freshness freshness = document.fingerprint().isEmpty() ? ProducerReport.Freshness.UNKNOWN
                    : fingerprints.contains(document.fingerprint()) ? ProducerReport.Freshness.CURRENT
                    : ProducerReport.Freshness.STALE;
            return new ProducerBindings(file, document.producer(), freshness, bindings, reading.problems(),
                    featureRoots.getOrDefault(document.fingerprint(), List.of()));
        } catch (IOException | RuntimeException e) {
            return new ProducerBindings(file, "", ProducerReport.Freshness.UNKNOWN, List.of(),
                    List.of("cannot be read: " + e.getMessage()), List.of());
        }
    }

    private static DiagnosticReport.Location rebased(DiagnosticReport.Location location, URI base,
                                                     Path workspaceRoot) {
        String uri = location.uri();
        return uri == null ? location
                : new DiagnosticReport.Location(rebased(uri, base, workspaceRoot), location.region());
    }

    /**
     * A URI reference read from the file at {@code base}, relative to the workspace root as the CLI's replies are, or
     * absolute when it is outside the workspace.
     */
    private static String rebased(String uri, URI base, Path workspaceRoot) {
        URI resolved = base.resolve(URI.create(uri));
        if ("file".equals(resolved.getScheme())) {
            try {
                Path path = Path.of(resolved).normalize();
                if (path.startsWith(workspaceRoot)) {
                    return InterchangeDiagnostics.uri(workspaceRoot.relativize(path).toString().replace('\\', '/'));
                }
            } catch (IllegalArgumentException e) {
                // a file URI with an authority: kept absolute
            }
        }
        return resolved.toASCIIString();
    }

    /**
     * The vocabulary read from {@code file}, its sources named as the CLI names places: a source relative to the file
     * becomes relative to the workspace root, as the CLI's replies are, or absolute when it is outside the workspace.
     */
    private static GherkinVocabulary rebased(GherkinVocabulary vocabulary, Path file, Path workspaceRoot) {
        URI base = file.toAbsolutePath().normalize().toUri();
        return vocabulary.toBuilder()
                .stepTypes(vocabulary.stepTypes().stream()
                        .map(step -> step.withSource(rebased(step.source(), base, workspaceRoot))).toList())
                .tagTypes(vocabulary.tagTypes().stream()
                        .map(tag -> tag.withSource(rebased(tag.source(), base, workspaceRoot))).toList())
                .replaceParameterTypes(vocabulary.parameterTypes().stream()
                        .map(type -> type.withSource(rebased(type.source(), base, workspaceRoot))).toList())
                .converters(vocabulary.converters().stream()
                        .map(converter -> new GherkinVocabulary.Converter(converter.kind(), converter.contentType(),
                                converter.type(), converter.steps(), rebased(converter.source(), base, workspaceRoot)))
                        .toList())
                .build();
    }

    private static @Nullable SourceLocation rebased(@Nullable SourceLocation source, URI base, Path workspaceRoot) {
        if (source == null) {
            return null;
        }
        return new SourceLocation(rebased(source.uri(), base, workspaceRoot), source.at(), source.symbol());
    }

    private static GherkinVocabulary mergeVocabularies(List<GherkinVocabulary> sources) {
        GherkinDialects dialects = GherkinDialects.standard();
        Map<String, TagType> tags = new LinkedHashMap<>();
        Map<String, StepType> steps = new LinkedHashMap<>();
        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            parameterTypes.put(builtIn.placeholder(), builtIn);
        }
        List<ParameterTypeSchema> limitedParameterTypes = new ArrayList<>();
        Set<String> docStringTypes = new LinkedHashSet<>();
        Set<GherkinVocabulary.Converter> converters = new LinkedHashSet<>();
        GherkinVocabulary.Origin origin = null;

        for (GherkinVocabulary vocab : sources) {
            for (GherkinDialect dialect : vocab.dialects().dialects()) {
                if (!dialect.languageCode().equals("en")) {
                    dialects = dialects.with(dialect, vocab.dialects().aliases(dialect).toArray(String[]::new));
                }
            }
            for (TagType tag : vocab.tagTypes()) {
                tags.putIfAbsent(tag.id(), tag);
            }
            for (StepType step : vocab.stepTypes()) {
                steps.putIfAbsent(step.id(), step);
            }
            for (ParameterTypeSchema param : vocab.parameterTypes()) {
                if (param.featureDirectories().isEmpty()) {
                    parameterTypes.put(param.placeholder(), param);
                } else {
                    // a later one limited to one of its directories stands for it there
                    limitedParameterTypes.removeIf(before -> before.placeholder().equals(param.placeholder())
                            && before.featureDirectories().stream().anyMatch(param.featureDirectories()::contains));
                    limitedParameterTypes.add(param);
                }
            }
            docStringTypes.addAll(vocab.docStringTypes());
            converters.addAll(vocab.converters());
            if (origin == null && vocab.origin() != null) {
                origin = vocab.origin();
            }
        }

        if (origin == null) {
            origin = new GherkinVocabulary.Origin("pickleflow-cli", Instant.now().toString(), "");
        }

        return GherkinVocabulary.builder()
                .dialects(dialects)
                .tagTypes(tags.values())
                .stepTypes(steps.values())
                .replaceParameterTypes(Stream.concat(parameterTypes.values().stream(), limitedParameterTypes.stream())
                        .toList())
                .docStringTypes(docStringTypes)
                .converters(converters)
                .origin(origin)
                .build();
    }
}
