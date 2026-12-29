package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.results.RunResults;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static io.github.pickleflow.cli.workspace.ShellCommands.isWindows;
import static io.github.pickleflow.cli.workspace.ShellCommands.quoteForShell;
import static io.github.pickleflow.cli.workspace.ShellCommands.substituteRunnerPlaceholders;

/**
 * Live language-agnostic workspace index merging {@code vocabulary.json} manifests into a single
 * {@link GherkinVocabulary} and {@link GherkinLanguage}.
 */
public final class WorkspaceIndex {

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
        Instant writtenAt = VocabularyFreshness.oldestWrite(vocabularies);
        long seen = changes.get();
        FoundFreshness found = foundFreshness;
        long now = clock.getAsLong();
        if (found != null && Objects.equals(found.writtenAt(), writtenAt) && found.changes() == seen
                && now - found.foundAt() < FRESHNESS_REUSED_FOR.toNanos()) {
            return found.freshness();
        }
        Freshness freshness = VocabularyFreshness.find(config, files, writtenAt);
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
    private final WorkspaceFiles files;
    private final ShellCommands commands;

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
        this.files = new WorkspaceFiles(config);
        this.commands = new ShellCommands(config);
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
                List<Path> vocabFiles = files.vocabularies();
                List<FeatureLanguages.Placed> loaded = new ArrayList<>();
                List<VocabularyProblem> problems = new ArrayList<>();

                for (Path file : vocabFiles) {
                    ProducerFiles.readVocabularyFile(file, config.workspaceRoot(), loaded, problems);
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
                for (Path file : files.reports()) {
                    reports.add(ProducerFiles.readReport(file, config.workspaceRoot(), fingerprints));
                }
                FeatureLanguages languages = buildLanguages(loaded);
                List<ProducerBindings> bindings = new ArrayList<>();
                for (Path file : files.bindings()) {
                    bindings.add(ProducerFiles.readBindings(file, config.workspaceRoot(), fingerprints, featureRoots));
                }
                Snapshot snapshot = new Snapshot(languages.everything(), languages, problems, vocabFiles, reports,
                        ProducerFiles.catalogs(files.catalogs(), problems), bindings);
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
                ProducerFiles::mergeVocabularies, vocabulary -> {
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
            ShellCommands.CommandResult result = commands.run("runner '" + selected.getKey() + "'", command,
                    Map.of(RESULTS_ENVIRONMENT, resultsFile.toString()));
            return new RunnerResult(selected.getKey(), command, result.exitCode(), result.output(),
                    RunResultFiles.read(resultsFile, config.workspaceRoot(), files));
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
        return files.discoverFeatureFiles(explicitPaths);
    }

    /**
     * Resolves {@code pathText} inside {@link WorkspaceConfig#workspaceRoot()} and rejects directory traversal outside
     * the workspace, including traversal through symbolic links.
     *
     * @param pathText relative or absolute path within the workspace
     * @return normalized absolute path inside the workspace
     */
    public Path resolveWorkspacePath(String pathText) {
        return files.resolveWorkspacePath(pathText);
    }

    /**
     * Formats {@code path} relative to {@link WorkspaceConfig#workspaceRoot()} using forward slashes.
     *
     * @param path path inside workspace
     * @return relative slash-separated path
     */
    public String relativize(Path path) {
        return files.relativize(path);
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
        ShellCommands.CommandResult result = commands.run("producer '" + producer.name() + "'", producer.run());
        if (!result.output().isBlank() && result.exitCode() != 0) {
            err.print(result.output());
            err.flush();
        }
        return new ProducerResult(producer.name(), result.exitCode(), result.output());
    }
}
