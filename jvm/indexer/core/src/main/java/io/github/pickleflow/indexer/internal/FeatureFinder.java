package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.indexer.api.FeatureSource;
import io.github.pickleflow.platform.api.FeatureLocation;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Discovers {@code .feature} files in configured directories or source-set resource directories.
 *
 * <p>Features found among the resources become a {@link FeatureLocation.Classpath}: the specification names them by
 * their class path paths, so it does not depend on where the project is checked out, and the runtime reads them
 * from the class path when a run starts. An explicit feature directory becomes a {@link FeatureLocation.Directory},
 * read from where it is.</p>
 */
public final class FeatureFinder {

    public record FeatureFile(String path, URI uri, @Nullable String text, @Nullable Path file, List<Feature> features) {
        FeatureFile(String path, URI uri, String text, Path file) {
            this(path, uri, text, file, List.of());
        }
    }

    public record Found(List<FeatureFile> files, List<FeatureLocation> locations) {}

    private FeatureFinder() {}

    public static Found find(List<Path> featureDirs, @Nullable Path classesDir, List<Path> resourceDirs,
                      List<String> classpathPrefixes, List<String> featureUris, List<FeatureSource> featureSources) {
        Found base = find(featureDirs, classesDir, resourceDirs, classpathPrefixes);
        if (featureUris.isEmpty()) {
            return base;
        }
        List<FeatureFile> files = new ArrayList<>(base.files());
        List<FeatureLocation> locations = new ArrayList<>(base.locations());
        for (String raw : featureUris) {
            String trimmed = raw.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            URI uri = URI.create(trimmed);
            FeatureSource source = null;
            for (FeatureSource candidate : featureSources) {
                if (candidate.accepts(uri)) {
                    source = candidate;
                    break;
                }
            }
            if (source == null) {
                throw new IllegalArgumentException("No FeatureSource accepts URI: " + uri);
            }
            List<Feature> features = List.copyOf(source.features(uri));
            String ssp = uri.getSchemeSpecificPart();
            String path = ssp == null || ssp.isBlank() ? trimmed : trimSlashes(ssp);
            files.add(new FeatureFile(path, uri, null, null, features));
            locations.add(new FeatureLocation.Read(path, uri, features));
        }
        return new Found(files, locations);
    }

    public static Found find(List<Path> featureDirs, @Nullable Path classesDir, List<String> classpathPrefixes) {
        return find(featureDirs, classesDir, List.of(), classpathPrefixes);
    }

    /**
     * @param featureDirs       explicit feature directories; when empty, the features are the resources'
     * @param classesDir        the class output, to guess the resource directory from when none is given
     * @param resourceDirs      the source directories the build copies to the class path
     * @param classpathPrefixes the resource directories to look in, or empty for all of them
     */
    public static Found find(List<Path> featureDirs, @Nullable Path classesDir, List<Path> resourceDirs,
                      List<String> classpathPrefixes) {
        List<FeatureFile> files = new ArrayList<>();
        List<FeatureLocation> locations = new ArrayList<>();
        if (!featureDirs.isEmpty()) {
            for (Path dir : featureDirs) {
                if (Files.isDirectory(dir)) {
                    List<FeatureFile> read = scan(dir, "", null);
                    files.addAll(read);
                    locations.add(new FeatureLocation.Directory(dir.toAbsolutePath().normalize().toUri()));
                }
            }
            return new Found(files, locations);
        }
        List<Path> roots = resourceRoots(classesDir, resourceDirs);
        List<String> prefixes = classpathPrefixes.isEmpty() ? List.of("") : classpathPrefixes;
        for (String prefix : prefixes) {
            String clean = trimSlashes(prefix);
            Map<String, FeatureFile> read = new TreeMap<>();
            for (Path root : roots) {
                Path sub = clean.isEmpty() ? root : root.resolve(clean);
                if (Files.isDirectory(sub)) {
                    for (FeatureFile file : scan(sub, clean.isEmpty() ? "" : clean + "/", "classpath:")) {
                        read.putIfAbsent(file.path(), file);
                    }
                }
            }
            if (!read.isEmpty()) {
                files.addAll(read.values());
                locations.add(new FeatureLocation.Classpath(clean, List.copyOf(read.keySet())));
            }
        }
        return new Found(files, locations);
    }

    /**
     * Where the resources are before the build copies them: the directories given, else for Gradle's class output
     * {@code <project>/build/classes/<language>/<sourceSet>} the source set's {@code src/<sourceSet>/resources}, and
     * then the class output itself, where Maven copies them before compiling.
     */
    private static List<Path> resourceRoots(@Nullable Path classesDir, List<Path> resourceDirs) {
        List<Path> roots = new ArrayList<>();
        for (Path dir : resourceDirs) {
            if (Files.isDirectory(dir)) {
                roots.add(dir);
            }
        }
        if (!resourceDirs.isEmpty() || classesDir == null) {
            return roots;
        }
        Path gradle = gradleResources(classesDir);
        if (gradle != null && Files.isDirectory(gradle)) {
            roots.add(gradle);
        }
        roots.add(classesDir);
        return roots;
    }

    private static List<FeatureFile> scan(Path root, String pathPrefix, @Nullable String uriScheme) {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.filter(file -> Files.isRegularFile(file) && file.getFileName().toString().endsWith(".feature"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list features under " + root, e);
        }
        List<FeatureFile> read = new ArrayList<>(paths.size());
        for (Path file : paths) {
            String path = pathPrefix + root.relativize(file).toString()
                    .replace(file.getFileSystem().getSeparator(), "/");
            URI uri = uriScheme != null ? URI.create(uriScheme + encodePath(path)) : file.toUri();
            try {
                read.add(new FeatureFile(path, uri, Files.readString(file, StandardCharsets.UTF_8), file));
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read " + file, e);
            }
        }
        return read;
    }

    static @Nullable Path gradleResources(Path output) {
        Path normalized = output.toAbsolutePath().normalize();
        int count = normalized.getNameCount();
        if (count < 5 || !normalized.getName(count - 3).toString().equals("classes")
                || !normalized.getName(count - 4).toString().equals("build")) {
            return null;
        }
        Path root = normalized.getRoot();
        if (root == null) {
            return null;
        }
        Path project = root.resolve(normalized.subpath(0, count - 4));
        return project.resolve("src").resolve(normalized.getName(count - 1).toString()).resolve("resources");
    }

    private static String trimSlashes(String path) {
        String trimmed = path.replace('\\', '/');
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String encodePath(String path) {
        try {
            return new URI(null, null, path, null).getRawPath();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(path, e);
        }
    }
}
