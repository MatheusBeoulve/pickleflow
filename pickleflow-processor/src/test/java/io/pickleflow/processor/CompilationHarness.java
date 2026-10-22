package io.pickleflow.processor;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Compiles Java source strings through {@link PickleFlowProcessor} using JDK 21's compiler API and loads generated
 * classes and {@code META-INF/services} entries from a temporary output directory.
 */
final class CompilationHarness {

    record SourceFile(String qualifiedName, String content) {}

    record Result(
            boolean success,
            List<Diagnostic<? extends JavaFileObject>> diagnostics,
            Path outputDir,
            Path generatedSourceDir
    ) implements AutoCloseable {

        URLClassLoader newClassLoader() throws IOException {
            return new URLClassLoader(
                    new URL[] {outputDir.toUri().toURL()},
                    CompilationHarness.class.getClassLoader());
        }

        String readServiceFile(String serviceInterface) throws IOException {
            Path path = outputDir.resolve("META-INF/services/" + serviceInterface);
            return Files.readString(path, StandardCharsets.UTF_8);
        }

        String readGeneratedSource(String qualifiedName) throws IOException {
            Path path = generatedSourceDir.resolve(qualifiedName.replace('.', '/') + ".java");
            return Files.readString(path, StandardCharsets.UTF_8);
        }

        List<String> errorMessages() {
            return diagnostics.stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .map(d -> d.getMessage(Locale.ROOT))
                    .toList();
        }

        @Override
        public void close() throws IOException {
            deleteRecursively(outputDir);
            deleteRecursively(generatedSourceDir);
        }
    }

    private CompilationHarness() {}

    static Result compile(Path tempRoot, SourceFile... sources) throws IOException {
        return compile(tempRoot, List.of(), List.of(), sources);
    }

    static Result compile(Path tempRoot, List<String> extraOptions, SourceFile... sources) throws IOException {
        return compile(tempRoot, List.of(), extraOptions, sources);
    }

    static Result compile(
            Path tempRoot,
            List<Path> extraClasspath,
            List<String> extraOptions,
            SourceFile... sources) throws IOException {
        JavaCompiler compiler = Objects.requireNonNull(
                ToolProvider.getSystemJavaCompiler(), "JDK compiler unavailable");
        Path outputDir = Files.createDirectories(tempRoot.resolve("classes-" + System.nanoTime()));
        Path genDir = Files.createDirectories(tempRoot.resolve("generated-" + System.nanoTime()));
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            fileManager.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(outputDir));
            fileManager.setLocationFromPaths(StandardLocation.SOURCE_OUTPUT, List.of(genDir));

            List<File> classpath = buildClasspath(extraClasspath);
            fileManager.setLocation(StandardLocation.CLASS_PATH, classpath);

            List<JavaFileObject> compilationUnits = new ArrayList<>(sources.length);
            for (SourceFile src : sources) {
                URI uri = URI.create("string:///" + src.qualifiedName().replace('.', '/') + ".java");
                compilationUnits.add(new SimpleJavaFileObject(uri, JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return src.content();
                    }
                });
            }

            List<String> options = new ArrayList<>(3 + extraOptions.size());
            options.add("--release");
            options.add("21");
            options.add("-Xlint:unchecked");
            options.addAll(extraOptions);
            JavaCompiler.CompilationTask task = compiler.getTask(
                    null, fileManager, diagnostics, options, null, compilationUnits);
            task.setProcessors(List.of(new PickleFlowProcessor()));
            boolean ok = Boolean.TRUE.equals(task.call());
            return new Result(ok, List.copyOf(diagnostics.getDiagnostics()), outputDir, genDir);
        }
    }

    private static List<File> buildClasspath(List<Path> extraClasspath) {
        Set<File> entries = new LinkedHashSet<>();
        for (Path extra : extraClasspath) {
            entries.add(extra.toFile());
        }
        addEntries(entries, System.getProperty("java.class.path"));
        addEntries(entries, System.getProperty("jdk.module.path"));
        return List.copyOf(entries);
    }

    private static void addEntries(Set<File> entries, String pathProp) {
        if (pathProp == null || pathProp.isBlank()) {
            return;
        }
        for (String part : pathProp.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (!part.isBlank()) {
                entries.add(new File(part));
            }
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            List<Path> paths = stream.sorted((a, b) -> b.compareTo(a)).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }
}
