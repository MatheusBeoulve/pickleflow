package io.pickleflow.processor;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.processor.api.FeatureSource;
import io.pickleflow.runtime.binding.JvmProblem;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/**
 * Finds the feature files of a compilation, at the locations {@value #OPTION} lists, or else where the build tool
 * keeps them: for Gradle, whose class output is {@code <project>/build/classes/<language>/<sourceSet>}, the source set's
 * resources {@code <project>/src/<sourceSet>/resources} (Gradle copies them to the class path in a task that may run
 * after compiling); otherwise the class output, where Maven copies resources before compiling. Either way a file is
 * named by its path there, as the class path resource it is when the specifications run.
 */
final class FeatureFiles {

    /** The processor option listing where features are, separated by commas. */
    static final String OPTION = "pickleflow.features";

    /**
     * A feature file found.
     *
     * @param path     where it is as a resource, such as {@code features/checkout.feature}: its directories make the
     *                 generated specification's package, and its node ids start with it
     * @param uri      where it was read, as its nodes' {@code uri}
     * @param text     its text, or {@code null} when a {@link FeatureSource} read it, giving only its features
     * @param features its features, when a {@link FeatureSource} read it
     * @param file     the file it was read from, for tools to open; {@code null} when a {@link FeatureSource} read it
     */
    record FeatureFile(String path, URI uri, @Nullable String text, List<Feature> features, @Nullable Path file) {}

    /**
     * The feature files found, and where they are, for the runtime to read them again when a run starts.
     *
     * @param files     the files
     * @param locations where they are
     */
    record Found(List<FeatureFile> files, List<FeatureLocation> locations) {}

    private final Filer filer;
    private final Messager messager;
    private final @Nullable ProblemReport problems;

    /** Finds feature files, telling what is wrong to the compiler only: for asking where the class output is. */
    FeatureFiles(Filer filer, Messager messager) {
        this(filer, messager, null);
    }

    FeatureFiles(Filer filer, Messager messager, @Nullable ProblemReport problems) {
        this.filer = filer;
        this.messager = messager;
        this.problems = problems;
    }

    /**
     * @param option the {@value #OPTION} option, or {@code null} when it is not given
     * @return the feature files found, each location's in path order, and their locations
     */
    Found find(@Nullable String option) {
        List<FeatureFile> found = new ArrayList<>();
        List<FeatureLocation> locations = new ArrayList<>();
        if (option == null || option.isBlank()) {
            Path output = classOutput();
            if (output == null) {
                messager.printMessage(Diagnostic.Kind.NOTE, "PickleFlow: the class output is not a directory; give "
                        + "the feature locations with -A" + OPTION);
                return new Found(found, locations);
            }
            Path resources = gradleResources(output);
            if (resources != null) {
                if (Files.isDirectory(resources)) {
                    classpath("", directory(resources, "", "classpath:", found), locations);
                }
            } else if (Files.isDirectory(output)) {
                classpath("", directory(output, "", "classpath:", found), locations);
            }
            return new Found(found, locations);
        }
        for (String entry : option.split(",", -1)) {
            String location = entry.strip();
            if (!location.isEmpty()) {
                try {
                    location(location, found, locations);
                } catch (IllegalArgumentException e) { // a malformed URI or path, such as InvalidPathException
                    error("cannot read the location " + location + ": " + e.getMessage());
                }
            }
        }
        return new Found(found, locations);
    }

    /** Adds a class path location, when it holds files: the runtime reads it in the entries holding them. */
    private static void classpath(String directory, List<FeatureFile> files, List<FeatureLocation> locations) {
        if (!files.isEmpty()) {
            locations.add(new FeatureLocation.Classpath(directory, files.stream().map(FeatureFile::path).toList()));
        }
    }

    private void location(String location, List<FeatureFile> found, List<FeatureLocation> locations) {
        if (location.startsWith("classpath:")) {
            String prefix = trimSlashes(location.substring("classpath:".length()));
            Path output = classOutput();
            if (output == null) {
                error("cannot read " + location + ": the class output is not a directory");
                return;
            }
            Path resources = gradleResources(output);
            Path candidate = resources != null
                    ? (prefix.isEmpty() ? resources : resources.resolve(prefix))
                    : (prefix.isEmpty() ? output : output.resolve(prefix));
            Path root = candidate;
            if (!Files.isDirectory(root) && resources != null) {
                Path fallback = prefix.isEmpty() ? output : output.resolve(prefix);
                if (Files.isDirectory(fallback)) {
                    root = fallback;
                }
            }
            if (!Files.isDirectory(root)) {
                error("no directory " + candidate + " for " + location);
                return;
            }
            classpath(prefix, directory(root, prefix.isEmpty() ? "" : prefix + "/", "classpath:", found), locations);
            return;
        }
        if (location.startsWith("file:")) {
            directoryAt(Path.of(URI.create(location)), location, found, locations);
            return;
        }
        if (location.matches("[A-Za-z][A-Za-z0-9+.-]+:.*") && !location.matches("[A-Za-z]:[\\\\/].*")) {
            fromSource(URI.create(location), found, locations);
            return;
        }
        directoryAt(Path.of(location).toAbsolutePath(), location, found, locations);
    }

    private void directoryAt(Path root, String location, List<FeatureFile> found, List<FeatureLocation> locations) {
        if (!Files.isDirectory(root)) {
            error("no directory " + root + " for " + location);
            return;
        }
        directory(root, "", null, found);
        locations.add(new FeatureLocation.Directory(root.toAbsolutePath().normalize().toUri()));
    }

    /**
     * Reads the {@code .feature} files under {@code root}.
     *
     * @param pathPrefix  what comes before each file's path below {@code root} in its resource path
     * @param uriScheme   {@code classpath:} to name files by their resource path, or {@code null} for their file URI
     * @return the files read
     */
    private List<FeatureFile> directory(Path root, String pathPrefix, @Nullable String uriScheme,
                                        List<FeatureFile> found) {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(file -> Files.isRegularFile(file) && file.getFileName().toString().endsWith(".feature"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list the features under " + root, e);
        }
        List<FeatureFile> read = new ArrayList<>(files.size());
        for (Path file : files) {
            String path = pathPrefix + root.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
            URI uri = uriScheme != null ? URI.create(uriScheme + encodePath(path)) : file.toUri();
            try {
                read.add(new FeatureFile(path, uri, Files.readString(file, StandardCharsets.UTF_8), List.of(), file));
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read " + file, e);
            }
        }
        found.addAll(read);
        return read;
    }

    private void fromSource(URI uri, List<FeatureFile> found, List<FeatureLocation> locations) {
        for (FeatureSource source : ServiceLoader.load(FeatureSource.class, FeatureFiles.class.getClassLoader())) {
            if (source.accepts(uri)) {
                List<Feature> features;
                try {
                    features = source.features(uri);
                } catch (RuntimeException e) {
                    error(source.getClass().getName() + " failed to read " + uri + ": " + e);
                    return;
                }
                String path = trimSlashes(uri.getSchemeSpecificPart());
                FeatureFile file = new FeatureFile(path.isEmpty() ? "features" : path, uri, null, List.copyOf(features),
                        null);
                found.add(file);
                locations.add(new FeatureLocation.Read(file.path(), uri, file.features()));
                return;
            }
        }
        error("no FeatureSource reads " + uri);
    }

    /**
     * @param output a class output directory
     * @return for Gradle's {@code <project>/build/classes/<language>/<sourceSet>}, the source set's resources
     *         {@code <project>/src/<sourceSet>/resources}; otherwise {@code null}
     */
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
        // <project>/build/classes/<language>/<sourceSet>: the project is all but the last four names
        Path project = root.resolve(normalized.subpath(0, count - 4));
        return project.resolve("src").resolve(normalized.getName(count - 1).toString()).resolve("resources");
    }

    /** The class output directory, or {@code null} when the compiler does not write to one. */
    @Nullable Path classOutput() {
        try {
            FileObject probe = filer.getResource(StandardLocation.CLASS_OUTPUT, "", "pickleflow.probe");
            URI uri = probe.toUri();
            return "file".equals(uri.getScheme()) ? Path.of(uri).getParent() : null;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private void error(String message) {
        String told = message + " (-A" + OPTION + ")";
        if (problems != null) {
            problems.glue(JvmProblem.FEATURES_NOT_FOUND, null, told);
        } else {
            messager.printMessage(Diagnostic.Kind.ERROR, "PickleFlow: " + told);
        }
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

    /** A resource path as the path of a URI: what may not appear in one percent-encoded. */
    private static String encodePath(String path) {
        try {
            return new URI(null, null, path, null).getRawPath();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(path, e);
        }
    }
}
