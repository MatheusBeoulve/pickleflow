package io.github.pickleflow.indexer.internal;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The files one indexer run writes to its output directory, listed in {@value #MANIFEST} so the next run can remove
 * them first. Maven writes the output into the class directories, which hold the user's classes as well: without the
 * list, a specification, its service entry or a bridge a run no longer generates would stay there and still load.
 */
public final class GeneratedOutput {

    /** The list of the files the last run wrote, by their paths in the output directory. */
    static final String MANIFEST = "META-INF/pickleflow/generated.txt";

    private final Path root;
    private final Set<String> written = new TreeSet<>();

    public GeneratedOutput(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    Path root() {
        return root;
    }

    /**
     * Deletes the files the previous run listed, and the directories that leaves empty. A path outside the output
     * directory is skipped: the list is the indexer's own, but it lives in a directory others write to.
     */
    public void removePrevious() {
        Path manifest = root.resolve(MANIFEST);
        if (!Files.isRegularFile(manifest)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(manifest, StandardCharsets.UTF_8);
            for (String line : lines) {
                String relative = line.strip();
                if (relative.isEmpty()) {
                    continue;
                }
                Path file = root.resolve(relative).normalize();
                if (file.startsWith(root) && !file.equals(root)) {
                    Files.deleteIfExists(file);
                    removeEmptyParents(file);
                }
            }
            Files.deleteIfExists(manifest);
            removeEmptyParents(manifest);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot remove the files the last PickleFlow run generated in " + root, e);
        }
    }

    /** Deletes the directories above {@code file} that hold nothing, up to the output directory. */
    private void removeEmptyParents(Path file) throws IOException {
        for (Path dir = file.getParent(); dir != null && dir.startsWith(root) && !dir.equals(root);
                dir = dir.getParent()) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> entries = Files.list(dir)) {
                if (entries.findAny().isPresent()) {
                    return;
                }
            }
            Files.delete(dir);
        }
    }

    /**
     * @param relative a path in the output directory, with {@code /} separators
     * @return the file to write there, recorded for the next run to remove
     */
    public Path file(String relative) {
        written.add(relative);
        return root.resolve(relative);
    }

    /** Lists the files this run wrote, for the next run. */
    public void writeManifest() {
        Path manifest = root.resolve(MANIFEST);
        StringBuilder text = new StringBuilder();
        for (String relative : written) {
            text.append(relative).append('\n');
        }
        try {
            Files.createDirectories(manifest.getParent());
            Files.writeString(manifest, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + manifest, e);
        }
    }

    /** Writes {@code bytes} as the class file of {@code binaryName}. */
    public void writeClass(String binaryName, byte[] bytes) {
        Path file = file(binaryName.replace('.', '/') + ".class");
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }

    /** Writes {@code data} as JSON to {@code file}, making its directories. */
    public static void writeJson(Path file, Map<String, ?> data) {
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

    /** Writes {@code text} in UTF-8 to {@code file}, making its directories. */
    public static void writeText(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }
}
