package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.Node;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/**
 * Programmatic runner executing {@link Node} streams, or features run through a {@link GlueProvider}, outside the
 * JUnit Platform.
 */
public final class PickleFlowRunner {

    private PickleFlowRunner() {}

    /**
     * Executes all {@link Node} items produced by {@code nodes} using default runtime collaborators.
     *
     * @param nodes stream of nodes to run (closed after materialization)
     * @return aggregate execution status
     */
    public static Status run(Stream<? extends Node> nodes) {
        Objects.requireNonNull(nodes, "nodes");
        ClassLoader classLoader = resolveClassLoader(Thread.currentThread().getContextClassLoader());
        return run(nodes, ObjectFactories.createRoot(classLoader), new DefaultEventBus(), classLoader);
    }

    /**
     * Executes all {@link Node} items produced by {@code nodes} with explicit runtime collaborators.
     *
     * @param nodes       stream of nodes to run (closed after materialization)
     * @param objects     root object factory (closed after execution)
     * @param events      event bus receiving lifecycle and user events
     * @param classLoader class loader used to discover {@link GlueProvider} services
     * @return aggregate execution status
     */
    public static Status run(
            Stream<? extends Node> nodes,
            ObjectFactory objects,
            DefaultEventBus events,
            ClassLoader classLoader) {
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(classLoader, "classLoader");

        List<Node> collected = new ArrayList<>();
        try (nodes) {
            nodes.forEach(item -> {
                Objects.requireNonNull(item, "Node stream must not emit null elements");
                collected.add(item);
            });
        }

        try (ObjectFactory rootObjects = objects) {
            subscribeListeners(classLoader, events, rootObjects);
            Context rootContext = defaultContext("root", PropertiesConfiguration.of(Map.of()), rootObjects, events);
            Status aggregate = Status.PASSED;
            for (Node node : collected) {
                Status outcome = node.run(rootContext);
                aggregate = DefaultSuite.combine(aggregate, outcome);
            }
            return aggregate;
        }
    }

    /**
     * Executes {@code features} through {@code glue} using the supplied runtime collaborators.
     *
     * @param glue     compiled or programmatic glue
     * @param features parsed features to execute
     * @param config   runtime configuration
     * @param objects  root dependency-injection factory (closed after execution)
     * @param events   event bus receiving lifecycle and user events
     * @return aggregate execution status
     */
    public static Status run(
            GlueProvider glue,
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
            glue.subscribe(events, rootObjects);
            Context rootContext = defaultContext("root", config, rootObjects, events);
            DefaultSuiteFactory factory = new DefaultSuiteFactory();
            GherkinSuiteAssembler assembler = new GherkinSuiteAssembler(List.of(glue));
            Suite suite = assembler.wrapSuite(factory.serial("PickleFlow"), features);
            for (Suite featureSuite : assembler.buildFeatureSuites(features, factory, Group.Strategy.SERIAL, 1)) {
                suite = suite.add(featureSuite);
            }
            return suite.run(rootContext);
        }
    }

    /**
     * Lets every {@link GlueProvider} visible to {@code classLoader} subscribe its {@code @OnEvent} methods to
     * {@code events} ({@link GlueProvider#subscribe}), so they observe the run that follows.
     *
     * @param classLoader class loader used to discover {@link GlueProvider} services
     * @param events      event source the listeners subscribe to
     * @param objects     root object factory the listeners (and their owning glue classes) resolve from
     */
    public static void subscribeListeners(ClassLoader classLoader, EventSource events, ObjectFactory objects) {
        Objects.requireNonNull(classLoader, "classLoader");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(objects, "objects");
        for (GlueProvider provider : ServiceLoader.load(GlueProvider.class, classLoader)) {
            provider.subscribe(events, objects);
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
