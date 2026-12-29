package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.indexer.PickleFlowIndexer;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Reads resources from the class path the indexer is given. What it cannot read it reports as a warning, once
 * per entry or file: a class or dialect there is then not seen.
 */
public final class ClasspathLookup implements AutoCloseable {

    private final List<Path> dirs = new ArrayList<>();
    private final List<Path> jarPaths = new ArrayList<>();
    private final Map<Path, @Nullable JarFile> openJars = new HashMap<>();
    private final List<String> warnings;
    private final Set<String> reported = new HashSet<>();

    public ClasspathLookup(List<Path> classpath, List<String> warnings) {
        this.warnings = warnings;
        for (Path entry : classpath) {
            if (Files.isDirectory(entry)) {
                dirs.add(entry);
            } else if (Files.isRegularFile(entry) && entry.getFileName().toString().endsWith(".jar")) {
                jarPaths.add(entry);
            }
        }
    }

    public @Nullable InputStream open(String resourcePath) {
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
    public boolean has(String resourcePath) {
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
