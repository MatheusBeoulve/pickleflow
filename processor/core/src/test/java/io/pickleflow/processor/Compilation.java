package io.pickleflow.processor;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Result;
import io.pickleflow.runtime.DefaultEngine;
import io.pickleflow.runtime.InterpolatingResolvers;
import io.pickleflow.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Processor;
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
import java.util.stream.Stream;

/**
 * Compiles Java sources with {@link PickleFlowProcessor}, the feature files already in the class output as Maven puts
 * them, then runs what it generated.
 */
final class Compilation {

    private final Path directory;
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Map<String, String> features = new LinkedHashMap<>();
    private final List<String> options = new ArrayList<>();
    private final List<Path> dependencies = new ArrayList<>();
    private final List<Path> ahead = new ArrayList<>();
    private final List<Processor> processors = new ArrayList<>();
    private Path classes;
    private final List<Diagnostic<? extends JavaFileObject>> diagnostics = new ArrayList<>();
    private boolean success;

    Compilation(Path directory) {
        this.directory = directory;
        this.classes = directory.resolve("classes");
    }

    /** Compiles into {@code relative} below the directory, as a build tool's layout would, not {@code classes}. */
    Compilation classesAt(String relative) {
        this.classes = directory.resolve(relative);
        return this;
    }

    /** Adds a source, named by its class, such as {@code shop.CartSteps}. */
    Compilation source(String className, String text) {
        sources.put(className, text);
        return this;
    }

    /** Writes a file at {@code relative} below the directory now, such as a feature in a source set's resources. */
    Compilation file(String relative, String text) {
        try {
            Path file = directory.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Puts a feature file in the class output, at its resource path. */
    Compilation feature(String path, String text) {
        features.put(path, text);
        return this;
    }

    /** Puts an earlier compilation's classes on the class path, as a dependency or the main code of tests. */
    Compilation dependsOn(Compilation earlier) {
        dependencies.add(earlier.classes());
        return this;
    }

    /** Puts {@code entry} on the run's class path ahead of the compilation's classes, as another jar may be. */
    Compilation aheadOnClassPath(Path entry) {
        ahead.add(entry);
        return this;
    }

    /** Runs {@code processor} along with PickleFlow's, before it. */
    Compilation processor(Processor processor) {
        processors.add(processor);
        return this;
    }

    Compilation option(String option) {
        options.add(option);
        return this;
    }

    Path classes() {
        return classes;
    }

    Compilation compile() {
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
                Path file = classes().resolve(feature.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, feature.getValue(), StandardCharsets.UTF_8);
            }
            Files.createDirectories(classes());
            Path generated = directory.resolve("generated");
            Files.createDirectories(generated);
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
            try (StandardJavaFileManager fileManager = javac.getStandardFileManager(collector, null,
                    StandardCharsets.UTF_8)) {
                List<String> arguments = new ArrayList<>(List.of("-d", classes().toString(), "-s",
                        generated.toString(), "-classpath", classpath(), "-encoding",
                        "UTF-8"));
                arguments.addAll(options);
                JavaCompiler.CompilationTask task = javac.getTask(null, fileManager, collector, arguments, null,
                        fileManager.getJavaFileObjectsFromPaths(files));
                List<Processor> all = new ArrayList<>(processors);
                all.add(new PickleFlowProcessor());
                task.setProcessors(all);
                success = task.call();
            }
            diagnostics.addAll(collector.getDiagnostics());
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String classpath() {
        List<String> entries = new ArrayList<>();
        dependencies.forEach(dependency -> entries.add(dependency.toString()));
        entries.add(System.getProperty("java.class.path"));
        String modulePath = System.getProperty("jdk.module.path");
        if (modulePath != null && !modulePath.isBlank()) {
            entries.add(modulePath);
        }
        return String.join(File.pathSeparator, entries);
    }

    boolean success() {
        return success;
    }

    /** The compiler's messages of {@code kind}. */
    List<String> messages(Diagnostic.Kind kind) {
        return diagnostics.stream()
                .filter(diagnostic -> diagnostic.getKind() == kind)
                .map(diagnostic -> diagnostic.getMessage(null))
                .toList();
    }

    /** The generated sources, by class name. */
    List<String> generated() {
        return generatedWithIndex().stream().filter(name -> !name.startsWith(Index.PACKAGE + ".")).toList();
    }

    /**
     * @return the generated classes, the index of the compilation's glue included
     */
    List<String> generatedWithIndex() {
        Path generated = directory.resolve("generated");
        try (Stream<Path> walk = Files.walk(generated)) {
            return walk.filter(Files::isRegularFile)
                    .map(file -> generated.relativize(file).toString().replace(file.getFileSystem().getSeparator(),
                            ".").replaceAll("\\.java$", ""))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The name of the specification it generated. */
    String specification() {
        return generated().stream()
                .filter(name -> name.startsWith(SpecificationWriter.PACKAGE + "."))
                .reduce((first, second) -> {
                    throw new AssertionError("two specifications: " + first + ", " + second);
                })
                .orElseThrow(() -> new AssertionError("no specification in " + generated()));
    }

    String generatedSource(String className) {
        try {
            return Files.readString(directory.resolve("generated").resolve(className.replace('.', '/') + ".java"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    ClassLoader loader() {
        try {
            List<URL> urls = new ArrayList<>();
            for (Path entry : ahead) {
                urls.add(entry.toUri().toURL());
            }
            urls.add(classes().toUri().toURL());
            for (Path dependency : dependencies) {
                urls.add(dependency.toUri().toURL());
            }
            return new URLClassLoader(urls.toArray(URL[]::new), Compilation.class.getClassLoader());
        } catch (MalformedURLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The launcher of what was generated, its placeholders reading {@code variables}. */
    Launcher launcher(Map<String, Object> variables, List<Event> events) {
        InterpolatingResolvers resolvers = new InterpolatingResolvers(DefaultInterpolator.standard(),
                context(variables));
        DefaultEngine engine = new DefaultEngine(resolvers, 1, Clock.systemUTC());
        return Launcher.builder(engine, new Objects(), resolvers)
                .discover(loader())
                .listener(events::add)
                .build();
    }

    Result run(Map<String, Object> variables, List<Event> events) {
        return launcher(variables, events).run();
    }

    Container plan() {
        return launcher(Map.of(), new ArrayList<>()).plan();
    }

    private static ExpressionContext context(Map<String, Object> variables) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(variables.get(name));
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

    /** A container making one glue object per lifetime that asks for it, with its no-argument constructor. */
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
        private final List<AutoCloseable> owned = Collections.synchronizedList(new ArrayList<>());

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
        public void onClose(AutoCloseable resource) {
            owned.add(resource);
        }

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
            List<AutoCloseable> closing;
            synchronized (owned) {
                closing = new ArrayList<>(owned);
                owned.clear();
            }
            Collections.reverse(closing);
            for (AutoCloseable resource : closing) {
                try {
                    resource.close();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }
}
