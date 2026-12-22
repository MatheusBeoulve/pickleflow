package io.pickleflow.indexer;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.indexer.api.FeatureSource;
import io.pickleflow.platform.api.FeatureLocation;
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
import java.util.stream.Stream;

/**
 * Discovers {@code .feature} files in configured directories or source-set resource directories.
 */
final class FeatureFinder {

    record FeatureFile(String path, URI uri, @Nullable String text, @Nullable Path file, List<Feature> features) {
        FeatureFile(String path, URI uri, String text, Path file) {
            this(path, uri, text, file, List.of());
        }
    }

    record Found(List<FeatureFile> files, List<FeatureLocation> locations) {}

    private FeatureFinder() {}

    static Found find(List<Path> featureDirs, @Nullable Path classesDir, List<String> classpathPrefixes,
                      List<String> featureUris, List<FeatureSource> featureSources) {
        Found base = find(featureDirs, classesDir, classpathPrefixes);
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

    static Found find(List<Path> featureDirs, @Nullable Path classesDir, List<String> classpathPrefixes) {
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
        if (classesDir != null) {
            Path root = gradleResources(classesDir);
            if (root == null || !Files.isDirectory(root)) {
                root = classesDir;
            }
            if (classpathPrefixes.isEmpty()) {
                if (Files.isDirectory(root)) {
                    List<FeatureFile> read = scan(root, "", "classpath:");
                    files.addAll(read);
                    if (!read.isEmpty()) {
                        locations.add(new FeatureLocation.Classpath("", read.stream().map(FeatureFile::path).toList()));
                    }
                }
            } else {
                for (String prefix : classpathPrefixes) {
                    String clean = trimSlashes(prefix);
                    Path sub = clean.isEmpty() ? root : root.resolve(clean);
                    if (!Files.isDirectory(sub) && Files.isDirectory(classesDir.resolve(clean))) {
                        sub = classesDir.resolve(clean);
                    }
                    if (Files.isDirectory(sub)) {
                        List<FeatureFile> read = scan(sub, clean.isEmpty() ? "" : clean + "/", "classpath:");
                        files.addAll(read);
                        if (!read.isEmpty()) {
                            locations.add(new FeatureLocation.Classpath(clean,
                                    read.stream().map(FeatureFile::path).toList()));
                        }
                    }
                }
            }
        }
        return new Found(files, locations);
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
