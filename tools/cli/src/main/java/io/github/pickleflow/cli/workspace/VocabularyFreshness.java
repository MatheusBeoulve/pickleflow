package io.github.pickleflow.cli.workspace;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.pickleflow.cli.workspace.WorkspaceGlobs.compileGlobs;
import static io.github.pickleflow.cli.workspace.WorkspaceGlobs.matchesAnyGlob;

/**
 * Finds whether loaded vocabularies are older than what their producers read, from file times alone: the files a
 * producer {@linkplain ProducerConfig#watch() watches} changed after the oldest vocabulary was written.
 */
final class VocabularyFreshness {

    private VocabularyFreshness() {}

    /** When the oldest of {@code vocabularies} was written; {@code null} when none can be read. */
    static @Nullable Instant oldestWrite(List<Path> vocabularies) {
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

    /**
     * How fresh vocabularies written at {@code writtenAt} are, by walking the workspace for watched files changed
     * since.
     *
     * @throws UncheckedIOException if the workspace cannot be walked
     */
    static WorkspaceIndex.Freshness find(WorkspaceConfig config, WorkspaceFiles files, @Nullable Instant writtenAt) {
        Map<ProducerConfig, List<PathMatcher>> watching = new LinkedHashMap<>();
        for (ProducerConfig producer : config.producers()) {
            if (!producer.watch().isEmpty()) {
                watching.put(producer, compileGlobs(producer.watch()));
            }
        }
        if (writtenAt == null || watching.isEmpty()) {
            return new WorkspaceIndex.Freshness(WorkspaceIndex.Freshness.Status.UNKNOWN, writtenAt, List.of(),
                    List.of());
        }
        Map<String, Instant> changed = new HashMap<>();
        Set<String> producers = new LinkedHashSet<>();
        Path root = config.workspaceRoot();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && WorkspaceFiles.IGNORED_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    Instant time = attrs.lastModifiedTime().toInstant();
                    if (!attrs.isRegularFile() || !time.isAfter(writtenAt)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String relative = files.relativize(file);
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
                .limit(WorkspaceIndex.Freshness.MAX_CHANGED).map(Map.Entry::getKey).toList();
        return new WorkspaceIndex.Freshness(changed.isEmpty() ? WorkspaceIndex.Freshness.Status.FRESH
                : WorkspaceIndex.Freshness.Status.STALE, writtenAt, newest, List.copyOf(producers));
    }
}
