package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.platform.api.FeatureLocation;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads the feature files of {@link FeatureLocation}s as they are when a run starts.
 */
public final class FeatureReader {

    /**
     * A feature file.
     *
     * @param path     its path, such as {@code features/checkout.feature}
     * @param uri      where it was read
     * @param text     its text; {@code null} for features read when compiling
     * @param features those features
     */
    public record Source(String path, URI uri, @Nullable String text, List<Feature> features) {}

    /** Guards the jar file systems registered by URI that this class opens and closes. */
    private static final Object REGISTERED_JARS = new Object();

    private FeatureReader() {}

    /**
     * @param locations where the features are
     * @param loader    the class loader whose class path holds class path features
     * @param own       the class path entry the specification was loaded from, if known
     * @return the files, each location's in path order, a path read once
     */
    public static List<Source> read(List<FeatureLocation> locations, ClassLoader loader, @Nullable URI own) {
        Map<String, Source> sources = new LinkedHashMap<>();
        for (FeatureLocation location : locations) {
            List<Source> found = switch (location) {
                case FeatureLocation.Classpath classpath -> classpath(classpath, loader, own);
                case FeatureLocation.Directory directory -> directory(Path.of(directory.directory()), "", null);
                case FeatureLocation.Read read -> List.of(new Source(read.path(), read.uri(), null, read.features()));
            };
            for (Source source : found) {
                sources.putIfAbsent(source.path(), source);
            }
        }
        return List.copyOf(sources.values());
    }

    /**
     * The {@code .feature} resources under the directory, in the class path entry the compilation found them in: the
     * entry the specification was loaded from when it holds the directory, as Maven's class output does, else the one
     * holding most of the files the compilation found, the first of a tie. Another entry's directory of the same name
     * is not the compilation's.
     */
    private static List<Source> classpath(FeatureLocation.Classpath location, ClassLoader loader,
                                          @Nullable URI own) {
        String directory = trimSlashes(location.directory());
        String prefix = directory.isEmpty() ? "" : directory + "/";
        List<Source> chosen = List.of();
        List<Source> ownEntry = null;
        long most = 0;
        try {
            for (URL root : Collections.list(loader.getResources(directory))) {
                List<Source> found = entry(root, prefix);
                long known = found.stream().filter(source -> location.files().contains(source.path())).count();
                boolean isOwn = own != null && isEntry(root, directory, own);
                if (isOwn) {
                    if (known > 0) {
                        return found;
                    }
                    ownEntry = found;
                }
                if (known > most) {
                    most = known;
                    chosen = found;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list the features under classpath:" + directory, e);
        }
        return most > 0 ? chosen : (ownEntry != null ? ownEntry : List.of());
    }

    /** Whether {@code root}, a class path directory, is {@code directory} of the entry {@code own}. */
    private static boolean isEntry(URL root, String directory, URI own) {
        String found = normalizeFileUri(root.toString());
        String expected = normalizeFileUri(own.toString());
        if (!expected.endsWith("/")) {
            expected += "/";
        }
        if (expected.endsWith(".jar/")) {
            expected = "jar:" + expected.substring(0, expected.length() - 1) + "!/";
        }
        String wanted = directory.isEmpty() ? expected : expected + directory;
        return trimTrailingSlash(found).equals(trimTrailingSlash(wanted));
    }

    /** Aligns {@code Path.toUri()} ({@code file:///...}) with {@code URL}/{@code CodeSource} ({@code file:/...}). */
    private static String normalizeFileUri(String uri) {
        if (uri.startsWith("file:///")) {
            return "file:/" + uri.substring("file:///".length());
        }
        if (uri.startsWith("jar:file:///")) {
            return "jar:file:/" + uri.substring("jar:file:///".length());
        }
        return uri;
    }

    private static String trimTrailingSlash(String text) {
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    private static List<Source> entry(URL root, String prefix) throws IOException {
        URI uri;
        try {
            uri = root.toURI();
        } catch (URISyntaxException e) {
            return List.of();
        }
        if ("file".equals(uri.getScheme())) {
            return directory(Path.of(uri), prefix, "classpath:");
        }
        if ("jar".equals(uri.getScheme())) {
            String inside = uri.getSchemeSpecificPart();
            int separator = inside.indexOf("!/");
            String entry = separator >= 0 ? inside.substring(separator + 1) : "/";
            if (separator >= 0 && inside.startsWith("file:")) {
                // A file system of this read's own: the one registered for the jar's URI is shared, and closing it
                // would break another thread reading the same jar
                try (FileSystem jar = FileSystems.newFileSystem(Path.of(URI.create(inside.substring(0, separator))))) {
                    return directory(jar.getPath(entry), prefix, "classpath:");
                }
            }
            return registeredJar(uri, entry, prefix);
        }
        return List.of();
    }

    /**
     * Reads a jar that is not a file, such as one nested in another, through the file system registered for its URI,
     * one read at a time: the one that opens it closes it.
     */
    private static List<Source> registeredJar(URI uri, String entry, String prefix) throws IOException {
        synchronized (REGISTERED_JARS) {
            FileSystem jar;
            boolean opened = false;
            try {
                jar = FileSystems.newFileSystem(uri, Map.of());
                opened = true;
            } catch (FileSystemAlreadyExistsException e) {
                jar = FileSystems.getFileSystem(uri);
            }
            try {
                return directory(jar.getPath(entry), prefix, "classpath:");
            } finally {
                if (opened) {
                    jar.close();
                }
            }
        }
    }

    /**
     * Reads the {@code .feature} files under {@code root}.
     *
     * @param pathPrefix what comes before each file's path below {@code root} in its path
     * @param uriScheme  {@code classpath:} to name files by their path, or {@code null} for their file URI
     */
    private static List<Source> directory(Path root, String pathPrefix, @Nullable String uriScheme) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(file -> Files.isRegularFile(file)
                            && file.getFileName().toString().endsWith(".feature"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list the features under " + root, e);
        }
        List<Source> sources = new ArrayList<>(files.size());
        for (Path file : files) {
            String path = pathPrefix + root.relativize(file).toString()
                    .replace(file.getFileSystem().getSeparator(), "/");
            URI uri = uriScheme != null ? URI.create(uriScheme + encodePath(path)) : file.toUri();
            try {
                sources.add(new Source(path, uri, Files.readString(file, StandardCharsets.UTF_8), List.of()));
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read " + file, e);
            }
        }
        return sources;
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

    /** A path as the path of a URI: what may not appear in one percent-encoded. */
    private static String encodePath(String path) {
        try {
            return new URI(null, null, path, null).getRawPath();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(path, e);
        }
    }
}
