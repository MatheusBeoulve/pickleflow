package io.github.pickleflow.compat.cucumber.runtime;

import io.github.pickleflow.indexer.PickleFlowIndexer;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Compiles Java glue sources without annotation processing, indexes them with {@link PickleFlowIndexer}, and runs the
 * resulting specification.
 */
final class CucumberCompilation {

    private final Path directory;
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Map<String, String> features = new LinkedHashMap<>();
    private final Path classes;
    private final List<Path> extraClasspath = new ArrayList<>();
    private final List<Diagnostic<? extends JavaFileObject>> diagnostics = new ArrayList<>();
    private final List<String> indexerErrors = new ArrayList<>();
    private final List<String> indexerWarnings = new ArrayList<>();
    private @Nullable ClassLoader cachedLoader;
    private boolean success;

    CucumberCompilation(Path directory) {
        this.directory = directory;
        this.classes = directory.resolve("classes");
    }

    CucumberCompilation source(String className, String text) {
        sources.put(className, text);
        return this;
    }

    CucumberCompilation feature(String path, String text) {
        features.put(path, text);
        return this;
    }

    CucumberCompilation dependsOn(CucumberCompilation dependency) {
        extraClasspath.add(dependency.classes);
        return this;
    }

    /**
     * @return the class output directory
     */
    Path classes() {
        return classes;
    }

    CucumberCompilation compile() {
        try {
            Path sourceRoot = directory.resolve("src");
            List<Path> files = new ArrayList<>();
            for (Map.Entry<String, String> source : sources.entrySet()) {
                Path file = sourceRoot.resolve(source.getKey().replace('.', '/') + ".java");
                Files.createDirectories(file.getParent());
                Files.writeString(file, source.getValue(), StandardCharsets.UTF_8);
                files.add(file);
            }
            for (Map.Entry<String, String> feature : features.entrySet()) {
                Path file = classes.resolve(feature.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, feature.getValue(), StandardCharsets.UTF_8);
            }
            Files.createDirectories(classes);
            Path generated = directory.resolve("generated");
            Files.createDirectories(generated);
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
            try (StandardJavaFileManager fileManager = javac.getStandardFileManager(
                    collector, null, StandardCharsets.UTF_8)) {
                List<String> arguments = List.of("-proc:none", "-parameters", "-d", classes.toString(),
                        "-s", generated.toString(), "-classpath", classpath(), "-encoding", "UTF-8");
                JavaCompiler.CompilationTask task = javac.getTask(null, fileManager, collector, arguments, null,
                        fileManager.getJavaFileObjectsFromPaths(files));
                success = task.call();
            }
            diagnostics.addAll(collector.getDiagnostics());
            if (success) {
                List<Path> cpPaths = new ArrayList<>();
                String cp = classpath();
                int start = 0;
                while (start <= cp.length()) {
                    int next = cp.indexOf(File.pathSeparatorChar, start);
                    String entry = next < 0 ? cp.substring(start) : cp.substring(start, next);
                    if (!entry.isBlank()) {
                        cpPaths.add(Path.of(entry));
                    }
                    if (next < 0) {
                        break;
                    }
                    start = next + 1;
                }
                PickleFlowIndexer.Result result = PickleFlowIndexer.run(PickleFlowIndexer.Options.of(
                        directory.getFileName().toString(), List.of(classes), classes, cpPaths,
                        features.isEmpty() ? List.of() : List.of(classes)));
                indexerErrors.addAll(result.errors());
                indexerWarnings.addAll(result.warnings());
                success = result.success();
            }
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String classpath() {
        String modulePath = System.getProperty("jdk.module.path");
        StringBuilder classpath = new StringBuilder(System.getProperty("java.class.path"));
        if (modulePath != null && !modulePath.isBlank()) {
            classpath.append(File.pathSeparator).append(modulePath);
        }
        for (Path dependency : extraClasspath) {
            classpath.append(File.pathSeparator).append(dependency);
        }
        return classpath.toString();
    }

    boolean success() {
        return success;
    }

    List<String> messages(Diagnostic.Kind kind) {
        List<String> out = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics) {
            if (diagnostic.getKind() == kind) {
                out.add(diagnostic.getMessage(null));
            }
        }
        if (kind == Diagnostic.Kind.ERROR) {
            out.addAll(indexerErrors);
        } else if (kind == Diagnostic.Kind.WARNING || kind == Diagnostic.Kind.MANDATORY_WARNING) {
            out.addAll(indexerWarnings);
        }
        return List.copyOf(out);
    }

    ClassLoader loader() {
        if (cachedLoader == null) {
            try {
                List<URL> urls = new ArrayList<>();
                urls.add(classes.toUri().toURL());
                for (Path dependency : extraClasspath) {
                    urls.add(dependency.toUri().toURL());
                }
                cachedLoader = new URLClassLoader(urls.toArray(URL[]::new),
                        CucumberCompilation.class.getClassLoader());
            } catch (MalformedURLException e) {
                throw new IllegalStateException(e);
            }
        }
        return cachedLoader;
    }

    Result run(List<Event> events) {
        DefaultEngine engine = new DefaultEngine(1, Clock.systemUTC());
        return Launcher.builder(engine, new Objects())
                .discover(loader())
                .listener(events::add)
                .build()
                .run();
    }

    private static final class Objects implements ObjectContainer {
        private final List<Class<?>> classes = new ArrayList<>();

        @Override
        public void addClass(Class<?> glueClass) {
            classes.add(glueClass);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Lifetime open(String scope) {
            return new TestLifetime(null, classes);
        }
    }

    private static final class TestLifetime implements Lifetime {
        private final @Nullable TestLifetime parent;
        private final List<Class<?>> classes;
        private final Map<Class<?>, Object> instances = Collections.synchronizedMap(new HashMap<>());

        TestLifetime(@Nullable TestLifetime parent, List<Class<?>> classes) {
            this.parent = parent;
            this.classes = classes;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            Object instance = instances.get(type);
            if (instance == null && parent != null && !classes.contains(type)) {
                return parent.getInstance(type);
            }
            if (instance == null) {
                if (!classes.contains(type)) {
                    throw new NoSuchElementException(type.getName());
                }
                try {
                    var constructor = type.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    instance = constructor.newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
                instances.put(type, instance);
            }
            return type.cast(instance);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String scope) {
            return new TestLifetime(this, classes);
        }

        @Override
        public void close() {
        }
    }
}
