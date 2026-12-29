package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.indexer.PickleFlowIndexer;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.IndexReader;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.IndexWriter;
import org.jboss.jandex.Indexer;
import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static io.github.pickleflow.indexer.PickleFlowIndexer.JANDEX_INDEX;
import static io.github.pickleflow.indexer.PickleFlowIndexer.PROJECT_MARKER;

/**
 * The Jandex indexes the indexer reads and writes: that of the compiled classes, which ships with them, and those
 * of the class path entries, which the glue may come from.
 */
public final class ClassIndexes {

    private ClassIndexes() {}

    public static Index indexLocalClasses(List<Path> classesDirs) {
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

    public static void writeJandexIndex(GeneratedOutput output, Index index) {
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

    public static void writeProjectMarker(GeneratedOutput output, String project) {
        GeneratedOutput.writeText(output.file(PROJECT_MARKER), project + "\n");
    }

    /**
     * Adds the Jandex indexes of the class path entries to {@code views}. An entry PickleFlow indexed, which carries
     * its {@value PickleFlowIndexer#PROJECT_MARKER}, holds glue the build needs: an index of it that cannot be read is
     * an error, else its {@code @Glue(LIBRARY)} steps would just be undefined. Another entry's index only helps
     * resolve types, so that one is a warning.
     */
    public static void loadExternalIndexes(List<Path> classpath, List<Path> localDirs, List<IndexView> views,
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
}
