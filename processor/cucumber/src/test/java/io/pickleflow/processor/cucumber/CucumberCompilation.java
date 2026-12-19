package io.pickleflow.processor.cucumber;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Result;
import io.pickleflow.processor.PickleFlowProcessor;
import io.pickleflow.runtime.DefaultEngine;
import io.pickleflow.runtime.InterpolatingResolvers;
import io.pickleflow.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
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

/**
 * Compiles Java glue sources with {@link PickleFlowProcessor} and runs the resulting specification.
 */
final class CucumberCompilation {

    private final Path directory;
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Map<String, String> features = new LinkedHashMap<>();
    private final Path classes;
    private final List<Path> extraClasspath = new ArrayList<>();
    private final List<Diagnostic<? extends JavaFileObject>> diagnostics = new ArrayList<>();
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
                List<String> arguments = List.of("-d", classes.toString(), "-s", generated.toString(),
                        "-classpath", classpath(), "-encoding", "UTF-8");
                JavaCompiler.CompilationTask task = javac.getTask(null, fileManager, collector, arguments, null,
                        fileManager.getJavaFileObjectsFromPaths(files));
                task.setProcessors(List.of(new PickleFlowProcessor()));
                success = task.call();
            }
            diagnostics.addAll(collector.getDiagnostics());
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
        return diagnostics.stream()
                .filter(diagnostic -> diagnostic.getKind() == kind)
                .map(diagnostic -> diagnostic.getMessage(null))
                .toList();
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
        InterpolatingResolvers resolvers = new InterpolatingResolvers(DefaultInterpolator.standard(), emptyContext());
        DefaultEngine engine = new DefaultEngine(resolvers, 1, Clock.systemUTC());
        return Launcher.builder(engine, new Objects(), resolvers)
                .discover(loader())
                .listener(events::add)
                .build()
                .run();
    }

    private static ExpressionContext emptyContext() {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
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
