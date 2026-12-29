package io.github.pickleflow.cli.workspace;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static io.github.pickleflow.cli.workspace.WorkspaceGlobs.compileGlobs;
import static io.github.pickleflow.cli.workspace.WorkspaceGlobs.isGlob;
import static io.github.pickleflow.cli.workspace.WorkspaceGlobs.matchesAnyGlob;

/**
 * The files of a workspace: paths resolved inside it and named relative to it, and the feature files, vocabularies,
 * diagnostics reports, code catalogs and bindings found in it, as {@code pickleflow.json} configures them or where
 * producers put them.
 */
final class WorkspaceFiles {

    /** The directories no workspace file is looked for in. */
    static final Set<String> IGNORED_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".intellijPlatform", "node_modules", ".venv", "venv", "__pycache__");
    private static final Set<String> BUILD_IGNORED_FEATURE_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".intellijPlatform", "node_modules", ".venv", "venv", "__pycache__",
            "build", "target", "out");

    private final WorkspaceConfig config;

    WorkspaceFiles(WorkspaceConfig config) {
        this.config = config;
    }

    /** @see WorkspaceIndex#discoverFeatureFiles(List) */
    List<Path> discoverFeatureFiles(@Nullable List<String> explicitPaths) {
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

    /** @see WorkspaceIndex#resolveWorkspacePath(String) */
    Path resolveWorkspacePath(String pathText) {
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

    /** @see WorkspaceIndex#relativize(Path) */
    String relativize(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (normalized.startsWith(config.workspaceRoot())) {
            return config.workspaceRoot().relativize(normalized).toString().replace('\\', '/');
        }
        return normalized.toString().replace('\\', '/');
    }

    /** The producers' vocabularies: those configured, else each found where producers put them. */
    List<Path> vocabularies() {
        return discover(config.vocabularies(), "vocabulary.json", true);
    }

    /** The producers' diagnostics reports: those configured, else each found where vocabularies are. */
    List<Path> reports() {
        return discover(config.diagnostics(), "diagnostics.json", false);
    }

    /** The producers' code catalogs: those configured, else each found where vocabularies are. */
    List<Path> catalogs() {
        return discover(config.catalogs(), "catalogs/", false);
    }

    /** The producers' bindings: those configured, else each found where vocabularies are. */
    List<Path> bindings() {
        return discover(config.bindings(), "bindings.json", false);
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

    private static List<Path> sortedList(Set<Path> paths) {
        List<Path> sorted = new ArrayList<>(paths);
        sorted.sort(Comparator.naturalOrder());
        return List.copyOf(sorted);
    }
}
