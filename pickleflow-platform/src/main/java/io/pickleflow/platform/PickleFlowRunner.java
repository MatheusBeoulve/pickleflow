package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.TestNode;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/**
 * Programmatic runner executing {@link ExecutableSpecification} factory methods, {@link TestNode} streams, or
 * {@link GlueDefinition} suites outside JUnit Platform.
 */
public final class PickleFlowRunner {

    private PickleFlowRunner() {}

    /**
     * Discovers and executes all {@link ExecutableSpecification}-annotated factory methods declared on {@code specClass}.
     *
     * @param specClass specification class declaring {@link ExecutableSpecification} factory methods
     * @return aggregate execution status
     */
    public static Status run(Class<?> specClass) {
        Objects.requireNonNull(specClass, "specClass");
        ClassLoader classLoader = resolveClassLoader(specClass.getClassLoader());
        return run(specClass, ObjectFactories.createRoot(classLoader), new DefaultEventBus());
    }

    /**
     * Discovers and executes all {@link ExecutableSpecification} factory methods declared on {@code specClass} with
     * explicit {@code objects} and {@code events} collaborators.
     *
     * @param specClass specification class declaring {@link ExecutableSpecification} factory methods
     * @param objects   root object factory (closed after execution)
     * @param events    event bus receiving lifecycle and user events
     * @return aggregate execution status
     */
    public static Status run(Class<?> specClass, ObjectFactory objects, DefaultEventBus events) {
        Objects.requireNonNull(specClass, "specClass");
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(events, "events");

        List<Method> specMethods = findSpecMethods(specClass);
        if (specMethods.isEmpty()) {
            throw new IllegalArgumentException(
                    "No @ExecutableSpecification methods found on " + specClass.getName());
        }

        ClassLoader classLoader = resolveClassLoader(specClass.getClassLoader());
        List<TestNode> nodes = new ArrayList<>();
        @Nullable Object instance = null;
        for (Method method : specMethods) {
            if (!Modifier.isStatic(method.getModifiers()) && instance == null) {
                instance = instantiate(specClass);
            }
            @Nullable Object target = Modifier.isStatic(method.getModifiers()) ? null : instance;
            try (Stream<? extends TestNode> stream = invokeSpecMethod(specClass, method, target)) {
                stream.forEach(item -> {
                    Objects.requireNonNull(item,
                            "@ExecutableSpecification method " + specClass.getName() + "#" + method.getName()
                                    + " emitted a null TestNode");
                    nodes.add(item);
                });
            }
        }
        return run(nodes.stream(), objects, events, classLoader);
    }

    /**
     * Executes all {@link TestNode} items produced by {@code nodes} using default runtime collaborators.
     *
     * @param nodes stream of test nodes to run (closed after materialization)
     * @return aggregate execution status
     */
    public static Status run(Stream<? extends TestNode> nodes) {
        Objects.requireNonNull(nodes, "nodes");
        ClassLoader classLoader = resolveClassLoader(Thread.currentThread().getContextClassLoader());
        return run(nodes, ObjectFactories.createRoot(classLoader), new DefaultEventBus(), classLoader);
    }

    /**
     * Executes all {@link TestNode} items produced by {@code nodes} with explicit runtime collaborators.
     *
     * @param nodes       stream of test nodes to run (closed after materialization)
     * @param objects     root object factory (closed after execution)
     * @param events      event bus receiving lifecycle and user events
     * @param classLoader class loader used to discover {@link GlueProvider} services
     * @return aggregate execution status
     */
    public static Status run(
            Stream<? extends TestNode> nodes,
            ObjectFactory objects,
            DefaultEventBus events,
            ClassLoader classLoader) {
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(classLoader, "classLoader");

        List<TestNode> collected = new ArrayList<>();
        try (nodes) {
            nodes.forEach(item -> {
                Objects.requireNonNull(item, "TestNode stream must not emit null elements");
                collected.add(item);
            });
        }

        try (ObjectFactory rootObjects = objects) {
            for (GlueProvider provider : ServiceLoader.load(GlueProvider.class, classLoader)) {
                provider.definition().registerEvents(events, rootObjects);
            }
            Context rootContext = defaultContext("root", PropertiesConfiguration.of(Map.of()), rootObjects, events);
            Status aggregate = Status.PASSED;
            for (TestNode node : collected) {
                Status outcome = node.run(rootContext);
                aggregate = combineStatus(aggregate, outcome);
            }
            return aggregate;
        }
    }

    /**
     * Executes {@code features} through {@code glue} using the supplied runtime collaborators.
     *
     * @param glue     compiled or programmatic glue definition
     * @param features parsed features to execute
     * @param config   runtime configuration
     * @param objects  root dependency-injection factory (closed after execution)
     * @param events   event bus receiving lifecycle and user events
     * @return aggregate execution status
     */
    public static Status run(
            GlueDefinition glue,
            List<Feature> features,
            Configuration config,
            ObjectFactory objects,
            DefaultEventBus events) {
        Objects.requireNonNull(glue, "glue");
        Objects.requireNonNull(features, "features");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(events, "events");
        try (ObjectFactory rootObjects = objects) {
            glue.registerEvents(events, rootObjects);
            Context rootContext = defaultContext("root", config, rootObjects, events);
            DefaultSuiteFactory factory = new DefaultSuiteFactory();
            GherkinSuiteAssembler assembler = new GherkinSuiteAssembler(glue);
            Suite suite = assembler.wrapSuite(factory.serial("PickleFlow"), features);
            for (Suite featureSuite : assembler.buildFeatureSuites(features, factory, Group.Strategy.SERIAL, 1)) {
                suite = suite.add(featureSuite);
            }
            return suite.run(rootContext);
        }
    }

    /**
     * Creates a root {@link Context} with a default empty {@link ExpressionEngine}.
     *
     * @param name    context name
     * @param config  configuration
     * @param objects root object factory
     * @param events  event bus
     * @return context instance
     */
    public static Context defaultContext(
            String name, Configuration config, ObjectFactory objects, DefaultEventBus events) {
        ExpressionEngine expressions = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return Optional.empty();
            }
        };
        return new DefaultContext(name, config, objects, expressions, events);
    }

    private static Status combineStatus(Status current, Status next) {
        if (next == Status.FAILED || current == Status.FAILED) {
            return Status.FAILED;
        }
        if (next == Status.PENDING || current == Status.PENDING) {
            return Status.PENDING;
        }
        if (next == Status.SKIPPED && current == Status.PASSED) {
            return Status.SKIPPED;
        }
        return current;
    }

    private static List<Method> findSpecMethods(Class<?> specClass) {
        List<Method> found = new ArrayList<>();
        for (@Nullable Class<?> current = specClass;
                current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!method.isSynthetic() && !method.isBridge()
                        && method.isAnnotationPresent(ExecutableSpecification.class)) {
                    found.add(method);
                }
            }
        }
        return found;
    }

    private static Object instantiate(Class<?> specClass) {
        try {
            Constructor<?> ctor = specClass.getDeclaredConstructor();
            ctor.trySetAccessible();
            return ctor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Failed to instantiate @ExecutableSpecification class " + specClass.getName(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Stream<? extends TestNode> invokeSpecMethod(
            Class<?> specClass, Method method, @Nullable Object target) {
        if (method.getParameterCount() != 0 || !Stream.class.isAssignableFrom(method.getReturnType())) {
            throw new IllegalStateException(
                    "@ExecutableSpecification method " + specClass.getName() + "#" + method.getName()
                            + " must take no parameters and return Stream<? extends TestNode>");
        }
        try {
            method.trySetAccessible();
            @Nullable Object returned = method.invoke(target);
            if (returned == null) {
                throw new IllegalStateException(
                        "@ExecutableSpecification method " + specClass.getName() + "#" + method.getName()
                                + " returned null");
            }
            return (Stream<? extends TestNode>) returned;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Failed to invoke @ExecutableSpecification method "
                            + specClass.getName() + "#" + method.getName(), e);
        }
    }

    private static ClassLoader resolveClassLoader(@Nullable ClassLoader candidate) {
        if (candidate != null) {
            return candidate;
        }
        @Nullable ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            return tccl;
        }
        @Nullable ClassLoader own = PickleFlowRunner.class.getClassLoader();
        return own != null ? own : ClassLoader.getSystemClassLoader();
    }
}
