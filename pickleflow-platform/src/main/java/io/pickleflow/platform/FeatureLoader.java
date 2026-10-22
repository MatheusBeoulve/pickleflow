package io.pickleflow.platform;

import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.api.Gherkin;
import io.pickleflow.gherkin.model.Feature;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Resolves {@code classpath:} and {@code file:} Extended Gherkin feature files or directories (recursively),
 * parses them in deterministic sorted order, and expands outlines.
 */
public final class FeatureLoader {

    private static final String FEATURE_SUFFIX = ".feature";

    private record FeatureSource(URI uri, String content) {}

    private FeatureLoader() {}

    /**
     * Loads and outline-expands features from single {@code .feature} URIs or directories containing
     * {@code .feature} files.
     *
     * @param classLoader class loader used to resolve {@code classpath:} URIs
     * @param uris        feature file or directory URIs
     * @return expanded feature models in declaration/sorted discovery order
     */
    public static List<Feature> load(ClassLoader classLoader, List<String> uris) {
        Objects.requireNonNull(classLoader, "classLoader");
        Objects.requireNonNull(uris, "uris");
        Gherkin gherkin = DefaultGherkin.standard();
        List<Feature> expanded = new ArrayList<>();
        for (String location : uris) {
            for (FeatureSource source : resolveSources(classLoader, location)) {
                for (Feature feature : gherkin.parse(source.content(), source.uri())) {
                    expanded.add(gherkin.expand(feature));
                }
            }
        }
        return List.copyOf(expanded);
    }

    private static List<FeatureSource> resolveSources(ClassLoader classLoader, String location) {
        Objects.requireNonNull(location, "location");
        try {
            if (location.startsWith("classpath:")) {
                String resource = normalizeResourcePath(location.substring("classpath:".length()));
                return resolveClasspath(classLoader, resource, location);
            }
            if (location.startsWith("file:")) {
                return resolvePath(Path.of(URI.create(location)), location);
            }
            Path path = Path.of(location);
            if (Files.exists(path)) {
                return resolvePath(path, location);
            }
            return resolveClasspath(classLoader, normalizeResourcePath(location), location);
        } catch (IOException | URISyntaxException e) {
            throw new IllegalStateException("Failed to read feature resource " + location, e);
        }
    }

    private static List<FeatureSource> resolvePath(Path path, String location) throws IOException {
        if (!Files.exists(path)) {
            throw new IllegalStateException("Feature resource not found: " + location);
        }
        if (Files.isDirectory(path)) {
            Map<String, FeatureSource> discovered = new TreeMap<>();
            collectDirectoryFeatures(path, "", discovered);
            if (discovered.isEmpty()) {
                throw new IllegalStateException("No .feature files found in directory: " + location);
            }
            return List.copyOf(discovered.values());
        }
        return List.of(new FeatureSource(path.toUri(), Files.readString(path, StandardCharsets.UTF_8)));
    }

    private static List<FeatureSource> resolveClasspath(
            ClassLoader classLoader,
            String resourcePath,
            String originalLocation) throws IOException, URISyntaxException {
        Enumeration<URL> urls = classLoader.getResources(resourcePath);
        Map<String, FeatureSource> discovered = new TreeMap<>();

        while (urls.hasMoreElements()) {
            URL url = urls.nextElement();
            String protocol = url.getProtocol();
            if ("file".equals(protocol)) {
                Path path = Path.of(url.toURI());
                if (Files.isDirectory(path)) {
                    collectDirectoryFeatures(path, resourcePath, discovered);
                } else if (Files.isRegularFile(path)) {
                    discovered.putIfAbsent(resourcePath,
                            new FeatureSource(path.toUri(), Files.readString(path, StandardCharsets.UTF_8)));
                }
            } else if ("jar".equals(protocol)) {
                collectJarFeatures(url, resourcePath, discovered);
            } else {
                try (InputStream in = url.openStream()) {
                    String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    discovered.putIfAbsent(resourcePath, new FeatureSource(url.toURI(), text));
                }
            }
        }

        if (discovered.isEmpty()) {
            throw new IllegalStateException("Feature resource not found: " + originalLocation);
        }
        return List.copyOf(discovered.values());
    }

    private static void collectDirectoryFeatures(
            Path rootDir,
            String keyPrefix,
            Map<String, FeatureSource> out) throws IOException {
        try (Stream<Path> walk = Files.walk(rootDir)) {
            List<Path> featureFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(FeatureLoader::hasFeatureExtension)
                    .toList();
            for (Path file : featureFiles) {
                String relative = rootDir.relativize(file).toString().replace('\\', '/');
                String key = keyPrefix.isEmpty() ? relative : keyPrefix + "/" + relative;
                out.putIfAbsent(key, new FeatureSource(file.toUri(), Files.readString(file, StandardCharsets.UTF_8)));
            }
        }
    }

    private static void collectJarFeatures(
            URL url,
            String resourcePath,
            Map<String, FeatureSource> out) throws IOException {
        URLConnection conn = url.openConnection();
        if (!(conn instanceof JarURLConnection jarConn)) {
            try (InputStream in = conn.getInputStream()) {
                out.putIfAbsent(resourcePath, new FeatureSource(
                        URI.create("classpath:" + resourcePath),
                        new String(in.readAllBytes(), StandardCharsets.UTF_8)));
            }
            return;
        }
        jarConn.setUseCaches(false);
        try (JarFile jar = jarConn.getJarFile()) {
            @Nullable String rawEntry = jarConn.getEntryName();
            String entryName = rawEntry == null ? "" : rawEntry;
            if (entryName.endsWith(FEATURE_SUFFIX)) {
                JarEntry single = jar.getJarEntry(entryName);
                if (single != null && !single.isDirectory()) {
                    try (InputStream in = jar.getInputStream(single)) {
                        out.putIfAbsent(entryName, new FeatureSource(
                                URI.create("classpath:" + entryName),
                                new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                    }
                    return;
                }
            }
            String prefix = entryName.isEmpty() || entryName.endsWith("/") ? entryName : entryName + "/";
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!entry.isDirectory() && name.startsWith(prefix) && name.endsWith(FEATURE_SUFFIX)) {
                    try (InputStream in = jar.getInputStream(entry)) {
                        out.putIfAbsent(name, new FeatureSource(
                                URI.create("classpath:" + name),
                                new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                    }
                }
            }
        }
    }

    private static boolean hasFeatureExtension(Path path) {
        @Nullable Path fileName = path.getFileName();
        return fileName != null && fileName.toString().endsWith(FEATURE_SUFFIX);
    }

    private static String normalizeResourcePath(String path) {
        String result = path;
        while (result.startsWith("/")) {
            result = result.substring(1);
        }
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
