package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.WorkspaceContext;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** Discovers compiled class roots and Java source roots within a {@link WorkspaceContext}. */
final class JvmWorkspaceRoots {

    static final String OPTION_CLASSPATH = "jvm.classpath";
    static final String OPTION_SOURCEPATH = "jvm.sourcepath";

    private static final List<String> CLASS_OUTPUT_DIRS = List.of(
            "target/classes",
            "target/test-classes",
            "build/classes/java/main",
            "build/classes/java/test",
            "build/classes/kotlin/main",
            "build/classes/kotlin/test");

    private static final List<String> SOURCE_DIRS = List.of(
            "src/main/java",
            "src/test/java");

    private JvmWorkspaceRoots() {}

    static List<Path> classRoots(WorkspaceContext context) {
        Objects.requireNonNull(context, "context");
        String configured = context.options().get(OPTION_CLASSPATH);
        if (configured != null && !configured.isBlank()) {
            return parsePathList(configured, context.roots(), false);
        }
        return discoverRelativeDirs(context.roots(), CLASS_OUTPUT_DIRS);
    }

    static List<Path> sourceRoots(WorkspaceContext context) {
        Objects.requireNonNull(context, "context");
        String configured = context.options().get(OPTION_SOURCEPATH);
        if (configured != null && !configured.isBlank()) {
            return parsePathList(configured, context.roots(), true);
        }
        return discoverRelativeDirs(context.roots(), SOURCE_DIRS);
    }

    private static List<Path> parsePathList(String raw, List<Path> workspaceRoots, boolean directoriesOnly) {
        Set<Path> found = new LinkedHashSet<>();
        Path base = workspaceRoots.isEmpty() ? null : workspaceRoots.get(0);
        int start = 0;
        while (start <= raw.length()) {
            int sep = raw.indexOf(File.pathSeparatorChar, start);
            String entry = sep < 0 ? raw.substring(start) : raw.substring(start, sep);
            String trimmed = entry.strip();
            if (!trimmed.isEmpty()) {
                Path path = Path.of(trimmed);
                Path resolved = path.isAbsolute() ? path : (base != null ? base.resolve(path) : null);
                if (resolved != null) {
                    Path normalized = resolved.toAbsolutePath().normalize();
                    if (directoriesOnly ? Files.isDirectory(normalized) : Files.exists(normalized)) {
                        found.add(normalized);
                    }
                }
            }
            if (sep < 0) {
                break;
            }
            start = sep + 1;
        }
        return List.copyOf(found);
    }

    private static List<Path> discoverRelativeDirs(List<Path> roots, List<String> candidates) {
        Set<Path> found = new LinkedHashSet<>();
        for (Path root : roots) {
            Path normalizedRoot = root.toAbsolutePath().normalize();
            if (!Files.isDirectory(normalizedRoot)) {
                continue;
            }
            collectCandidates(normalizedRoot, candidates, found);
            for (Path sub : subdirectoriesUpToDepth2(normalizedRoot)) {
                collectCandidates(sub, candidates, found);
            }
        }
        return List.copyOf(found);
    }

    private static void collectCandidates(Path dir, List<String> candidates, Set<Path> found) {
        for (String candidate : candidates) {
            Path resolved = dir.resolve(candidate).normalize();
            if (Files.isDirectory(resolved)) {
                found.add(resolved);
            }
        }
    }

    private static List<Path> subdirectoriesUpToDepth2(Path root) {
        List<Path> dirs = new ArrayList<>();
        for (Path level1 : listSubdirs(root)) {
            dirs.add(level1);
            dirs.addAll(listSubdirs(level1));
        }
        return dirs;
    }

    private static List<Path> listSubdirs(Path dir) {
        List<Path> subdirs = new ArrayList<>();
        try (Stream<Path> entries = Files.list(dir)) {
            entries.filter(Files::isDirectory)
                    .filter(path -> !isIgnoredDir(path.getFileName()))
                    .sorted()
                    .forEach(subdirs::add);
        } catch (IOException ignored) {
            // unreadable directory
        }
        return subdirs;
    }

    private static boolean isIgnoredDir(@Nullable Path fileName) {
        if (fileName == null) {
            return true;
        }
        String name = fileName.toString();
        return name.startsWith(".") || name.equals("target") || name.equals("build") || name.equals("node_modules");
    }
}
