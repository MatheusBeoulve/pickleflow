package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.jspecify.annotations.Nullable;

import java.lang.module.ModuleDescriptor;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The vocabulary a class path defines: English ({@link GherkinDialects#standard()}; other dialects are opt-in, with
 * {@link GherkinVocabulary#toBuilder()}) and the {@code @Meta} tag types read from class files
 * ({@link ClassFileTagTypes}, no class loaded).
 *
 * <p>Supports both scanning a {@link ClassLoader} together with the host JVM classpath and isolated scanning over an
 * explicit collection of project roots ({@link #scan(Collection)}). Each scan stamps the returned
 * {@link GherkinVocabulary} with an {@link GherkinVocabulary.Origin} holding its digest computed by
 * {@link #fingerprint(ClassLoader)} or {@link #fingerprint(Collection)} without opening {@code .jar} archives or parsing
 * bytecode. Hosts with their own cache can use {@link #scanIfChanged} to skip unchanged scans, while JVM callers can
 * use {@link #cached} for automatic in-memory LRU caching keyed by fingerprint.</p>
 *
 * <pre>{@code
 * GherkinVocabulary vocabulary = ClasspathVocabulary.cached(projectLoader).vocabulary();
 * }</pre>
 *
 * @since 1.0.0
 */
public final class ClasspathVocabulary {

    private static final int MAX_CACHE_ENTRIES = 16;
    private static final String PRODUCER = resolveProducer();
    private static final Object CACHE_LOCK = new Object();
    private static final Map<String, Scan> CACHE = new LinkedHashMap<>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Scan> eldest) {
            return size() > MAX_CACHE_ENTRIES;
        }
    };

    private ClasspathVocabulary() {}

    /**
     * What a scan found.
     *
     * @param vocabulary the vocabulary, stamped with its {@link GherkinVocabulary#origin()}
     * @param problems   the tag types left out: unreadable ones ({@link VocabularyProblem.Code#INVALID}), and ones using
     *                   a name an earlier one (by class name) uses ({@link VocabularyProblem.Code#DUPLICATE}); the path
     *                   is the annotation's class name
     * @param tagClasses canonical tag name → binary class name for each scanned {@code @Meta} tag type
     */
    public record Scan(GherkinVocabulary vocabulary, List<VocabularyProblem> problems, Map<String, String> tagClasses) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Scan {
            Objects.requireNonNull(vocabulary, "vocabulary");
            problems = List.copyOf(problems);
            tagClasses = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(tagClasses, "tagClasses")));
        }

        /**
         * @param vocabulary the vocabulary, stamped with its {@link GherkinVocabulary#origin()}
         * @param problems   the tag types left out
         */
        public Scan(GherkinVocabulary vocabulary, List<VocabularyProblem> problems) {
            this(vocabulary, problems, Map.of());
        }

        /**
         * @return the classpath fingerprint recorded on {@link #vocabulary()}'s origin, or empty when absent
         */
        public String fingerprint() {
            GherkinVocabulary.Origin origin = vocabulary.origin();
            return origin != null ? origin.fingerprint() : "";
        }

        /**
         * Finds the binary class name of the {@code @Meta} annotation declaring {@code tag} (canonical name or alias,
         * with or without a leading {@code @}, ignoring case).
         *
         * @param tag a tag name or alias
         * @return the annotation's binary class name, or empty if unknown or not backed by a scanned JVM class
         */
        public Optional<String> tagClass(String tag) {
            Optional<TagType> found = vocabulary.tagType(Objects.requireNonNull(tag, "tag"));
            if (found.isEmpty()) {
                return Optional.empty();
            }
            return Optional.ofNullable(tagClasses.get(found.get().name()));
        }
    }

    /**
     * Computes a deterministic SHA-256 fingerprint of the host JVM's class path and module path without opening
     * {@code .jar} archives or parsing bytecode.
     *
     * @return the digest (prefixed with {@code sha256:})
     */
    public static String fingerprint() {
        return fingerprint((ClassLoader) null);
    }

    /**
     * Computes a deterministic SHA-256 fingerprint of the classpath, module path, and {@code loader} without opening
     * {@code .jar} archives or parsing bytecode.
     *
     * @param loader a project's class loader, or {@code null} for the JVM class path and module path alone
     * @return the digest (prefixed with {@code sha256:})
     */
    public static String fingerprint(@Nullable ClassLoader loader) {
        return ClasspathFingerprint.of(loader);
    }

    /**
     * Computes a deterministic SHA-256 fingerprint of an explicit collection of classpath roots (directories or
     * archives) without opening {@code .jar} archives or parsing bytecode.
     *
     * @param roots classpath roots to fingerprint in order
     * @return the digest (prefixed with {@code sha256:})
     */
    public static String fingerprint(Collection<Path> roots) {
        return ClasspathFingerprint.ofPaths(normalizeRoots(roots));
    }

    /**
     * @return the vocabulary defined by the host JVM's class path and module path, stamped with its fingerprint
     */
    public static Scan scan() {
        return scan((ClassLoader) null);
    }

    /**
     * @param loader a project's class loader, scanned with the class path, or {@code null} for the class path alone
     * @return the vocabulary it defines, stamped with its classpath fingerprint
     */
    public static Scan scan(@Nullable ClassLoader loader) {
        return scanWithFingerprint(loader, ClasspathFingerprint.of(loader));
    }

    /**
     * Scans only the given classpath roots (directories or {@code .jar} archives) for {@code @Meta} types, reading
     * class files without loading a class, and without scanning the host JVM's own class path.
     *
     * @param roots project classpath directories and archives, in order
     * @return the vocabulary defined by {@code roots}, stamped with {@link #fingerprint(Collection)}
     */
    public static Scan scan(Collection<Path> roots) {
        Set<Path> unique = normalizeRoots(roots);
        return scanRootsWithFingerprint(unique, ClasspathFingerprint.ofPaths(unique));
    }

    /**
     * Rescans the host JVM's class path only when {@link #fingerprint()} differs from {@code previous}'s origin
     * fingerprint.
     *
     * @param previous a previously cached vocabulary, or {@code null} to force a scan
     * @return a new scan when changed (or when {@code previous} lacks an origin fingerprint), else empty
     */
    public static Optional<Scan> scanIfChanged(@Nullable GherkinVocabulary previous) {
        return scanIfChanged((ClassLoader) null, previous);
    }

    /**
     * Rescans the host JVM's class path only when {@link #fingerprint()} differs from {@code previousFingerprint}.
     *
     * @param previousFingerprint a previously recorded fingerprint, or {@code null}/empty to force a scan
     * @return a new scan when changed, else empty
     */
    public static Optional<Scan> scanIfChanged(@Nullable String previousFingerprint) {
        return scanIfChanged((ClassLoader) null, previousFingerprint);
    }

    /**
     * Rescans only when the current classpath fingerprint differs from {@code previous}'s origin fingerprint.
     *
     * @param loader   a project's class loader, or {@code null} for the class path alone
     * @param previous a previously cached vocabulary, or {@code null} to force a scan
     * @return a new scan when changed (or when {@code previous} lacks an origin fingerprint), else empty
     */
    public static Optional<Scan> scanIfChanged(@Nullable ClassLoader loader, @Nullable GherkinVocabulary previous) {
        return scanIfChanged(loader, originFingerprint(previous));
    }

    /**
     * Rescans only when {@link #fingerprint(ClassLoader)} differs from {@code previousFingerprint}.
     *
     * @param loader              a project's class loader, or {@code null} for the class path alone
     * @param previousFingerprint a previously recorded fingerprint, or {@code null}/empty to force a scan
     * @return a new scan when changed, else empty
     */
    public static Optional<Scan> scanIfChanged(@Nullable ClassLoader loader, @Nullable String previousFingerprint) {
        String current = ClasspathFingerprint.of(loader);
        if (matches(current, previousFingerprint)) {
            return Optional.empty();
        }
        return Optional.of(scanWithFingerprint(loader, current));
    }

    /**
     * Rescans {@code roots} only when {@link #fingerprint(Collection)} differs from {@code previous}'s origin
     * fingerprint.
     *
     * @param roots    project classpath directories and archives, in order
     * @param previous a previously cached vocabulary, or {@code null} to force a scan
     * @return a new scan when changed (or when {@code previous} lacks an origin fingerprint), else empty
     */
    public static Optional<Scan> scanIfChanged(Collection<Path> roots, @Nullable GherkinVocabulary previous) {
        return scanIfChanged(roots, originFingerprint(previous));
    }

    /**
     * Rescans {@code roots} only when {@link #fingerprint(Collection)} differs from {@code previousFingerprint}.
     *
     * @param roots               project classpath directories and archives, in order
     * @param previousFingerprint a previously recorded fingerprint, or {@code null}/empty to force a scan
     * @return a new scan when changed, else empty
     */
    public static Optional<Scan> scanIfChanged(Collection<Path> roots, @Nullable String previousFingerprint) {
        Set<Path> unique = normalizeRoots(roots);
        String current = ClasspathFingerprint.ofPaths(unique);
        if (matches(current, previousFingerprint)) {
            return Optional.empty();
        }
        return Optional.of(scanRootsWithFingerprint(unique, current));
    }

    /**
     * Returns a cached {@link Scan} when {@link #fingerprint()} matches a previous in-memory scan, or scans the host
     * JVM's class path and caches the new result otherwise.
     *
     * @return the current scan
     */
    public static Scan cached() {
        return cached((ClassLoader) null);
    }

    /**
     * Returns a cached {@link Scan} when {@link #fingerprint(ClassLoader)} matches a previous in-memory scan, or scans
     * and caches the new result otherwise.
     *
     * @param loader a project's class loader, or {@code null} for the class path alone
     * @return the current scan
     */
    public static Scan cached(@Nullable ClassLoader loader) {
        String current = ClasspathFingerprint.of(loader);
        Scan hit = cacheGet(current);
        if (hit != null) {
            return hit;
        }
        return cachePutIfAbsent(current, scanWithFingerprint(loader, current));
    }

    /**
     * Returns a cached {@link Scan} when {@link #fingerprint(Collection)} matches a previous in-memory scan, or scans
     * {@code roots} in isolation and caches the new result otherwise.
     *
     * @param roots project classpath directories and archives, in order
     * @return the current scan
     */
    public static Scan cached(Collection<Path> roots) {
        Set<Path> unique = normalizeRoots(roots);
        String current = ClasspathFingerprint.ofPaths(unique);
        Scan hit = cacheGet(current);
        if (hit != null) {
            return hit;
        }
        return cachePutIfAbsent(current, scanRootsWithFingerprint(unique, current));
    }

    static void clearCache() {
        synchronized (CACHE_LOCK) {
            CACHE.clear();
        }
    }

    static int cacheSize() {
        synchronized (CACHE_LOCK) {
            return CACHE.size();
        }
    }

    private static @Nullable Scan cacheGet(String fingerprint) {
        synchronized (CACHE_LOCK) {
            return CACHE.get(fingerprint);
        }
    }

    private static Scan cachePutIfAbsent(String fingerprint, Scan scanned) {
        synchronized (CACHE_LOCK) {
            Scan raced = CACHE.get(fingerprint);
            if (raced != null) {
                return raced;
            }
            CACHE.put(fingerprint, scanned);
        }
        return scanned;
    }

    private static @Nullable String originFingerprint(@Nullable GherkinVocabulary previous) {
        GherkinVocabulary.Origin origin = previous != null ? previous.origin() : null;
        return origin != null ? origin.fingerprint() : null;
    }

    private static boolean matches(String current, @Nullable String previousFingerprint) {
        return previousFingerprint != null && !previousFingerprint.isEmpty() && current.equals(previousFingerprint);
    }

    private static Set<Path> normalizeRoots(Collection<Path> roots) {
        Objects.requireNonNull(roots, "roots");
        Set<Path> unique = new LinkedHashSet<>();
        for (Path root : roots) {
            unique.add(Objects.requireNonNull(root, "root").toAbsolutePath().normalize());
        }
        return unique;
    }

    private static Scan scanWithFingerprint(@Nullable ClassLoader loader, String fingerprint) {
        return buildScan(ClassFileTagTypes.scan(loader), fingerprint);
    }

    private static Scan scanRootsWithFingerprint(Set<Path> roots, String fingerprint) {
        if (roots.isEmpty()) {
            GherkinVocabulary.Origin origin = new GherkinVocabulary.Origin(PRODUCER, Instant.now().toString(),
                    fingerprint);
            return new Scan(GherkinVocabulary.builder().origin(origin).build(), List.of(), Map.of());
        }
        return buildScan(ClassFileTagTypes.scan(roots), fingerprint);
    }

    private static Scan buildScan(ClassFileTagTypes found, String fingerprint) {
        GherkinDialects dialects = GherkinDialects.standard();
        List<VocabularyProblem> problems = new ArrayList<>();
        found.unreadable().forEach((type, reason) ->
                problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, type, reason)));
        List<TagType> tagTypes = new ArrayList<>();
        Map<String, String> tagClasses = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (Map.Entry<String, TagType> entry : found.byClass().entrySet()) {
            TagType type = entry.getValue();
            List<String> keys = type.names().stream().map(name -> name.toLowerCase(Locale.ROOT)).toList();
            if (keys.stream().anyMatch(names::contains)) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE, type.name(),
                        "@" + type.name() + " uses a name another @Meta type uses"));
                continue;
            }
            names.addAll(keys);
            tagTypes.add(type);
            tagClasses.put(type.name(), entry.getKey());
        }
        GherkinVocabulary.Origin origin = new GherkinVocabulary.Origin(PRODUCER, Instant.now().toString(), fingerprint);
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().dialects(dialects).tagTypes(tagTypes)
                .valueSyntax(ValueSyntax.DEFAULT).origin(origin).build();
        return new Scan(vocabulary, problems, tagClasses);
    }

    private static String resolveProducer() {
        ModuleDescriptor descriptor = ClasspathVocabulary.class.getModule().getDescriptor();
        if (descriptor != null) {
            String version = descriptor.rawVersion().orElse(null);
            if (version != null && !version.isBlank()) {
                return "PickleFlow " + version;
            }
        }
        Package pkg = ClasspathVocabulary.class.getPackage();
        if (pkg != null) {
            String version = pkg.getImplementationVersion();
            if (version != null && !version.isBlank()) {
                return "PickleFlow " + version;
            }
        }
        return "PickleFlow";
    }
}
