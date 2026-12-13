package io.pickleflow.runner.core;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Node;
import io.pickleflow.reporting.api.ReporterFactory;
import io.pickleflow.runtime.DefaultEngine;
import io.pickleflow.runtime.InterpolatingResolvers;
import io.pickleflow.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Shared bootstrap assembling a configured {@link Launcher} from {@link java.util.ServiceLoader}-discovered
 * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, {@link ExpressionEngineProvider}, and
 * {@link ReporterFactory} implementations.
 */
public final class PickleFlowRuntime {

    /** Configuration key for execution parallelism ({@code 0} lets the engine choose). */
    public static final String PARALLELISM_KEY = "pickleflow.parallelism";
    /** Configuration key holding a PickleFlow Query Language filter expression. */
    public static final String QUERY_KEY = "pickleflow.query";
    /** Configuration key toggling restricted expression evaluation. */
    public static final String RESTRICTED_KEY = "pickleflow.expression.restricted";

    private PickleFlowRuntime() {}

    /**
     * Starts a builder using {@code loader} for classpath and {@link ServiceLoader} discovery.
     *
     * @param loader class loader for discovery
     * @return runtime builder
     */
    public static Builder builder(ClassLoader loader) {
        return new Builder(loader);
    }

    /**
     * Convenience shortcut assembling a {@link Launcher} from classpath discovery, configuration overrides,
     * node selection, and extra listeners.
     *
     * @param loader         class loader for discovery
     * @param overrides      highest-precedence configuration overrides
     * @param selection      additional node filter predicate
     * @param extraListeners listeners attached after configured reporters
     * @return assembled launcher
     */
    public static Launcher assemble(ClassLoader loader, Map<String, String> overrides,
                                    Predicate<Node> selection, List<EventListener> extraListeners) {
        Builder builder = builder(loader).overrides(overrides).select(selection);
        for (EventListener listener : extraListeners) {
            builder.listener(listener);
        }
        return builder.build();
    }

    private static Configuration resolveConfiguration(ClassLoader loader, Map<String, String> overrides) {
        return ServiceLoader.load(ConfigurationProvider.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .max(Comparator.comparingInt(ConfigurationProvider::priority))
                .map(provider -> provider.create(loader, overrides))
                .orElseGet(() -> emptyConfiguration(overrides));
    }

    private static ObjectContainer resolveObjectContainer(Configuration configuration, ClassLoader loader) {
        return ServiceLoader.load(ObjectContainerProvider.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .max(Comparator.comparingInt(ObjectContainerProvider::priority))
                .map(provider -> provider.create(configuration, loader))
                .orElseThrow(() -> new IllegalStateException(
                        "No ObjectContainerProvider found on classpath via ServiceLoader"));
    }

    private static @Nullable ExpressionEngine resolveExpressionEngine(Configuration configuration, ClassLoader loader) {
        Optional<ExpressionEngineProvider> provider = ServiceLoader.load(ExpressionEngineProvider.class, loader)
                .stream()
                .map(ServiceLoader.Provider::get)
                .max(Comparator.comparingInt(ExpressionEngineProvider::priority));
        if (provider.isPresent()) {
            return provider.get().create(configuration, loader);
        }
        return ServiceLoader.load(ExpressionEngine.class, loader).findFirst().orElse(null);
    }

    private static Configuration emptyConfiguration(Map<String, String> overrides) {
        Map<String, String> copy = Map.copyOf(overrides);
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                String raw = copy.get(key);
                if (raw == null) {
                    return Optional.empty();
                }
                if (clazz == String.class) {
                    return Optional.of(clazz.cast(raw));
                }
                if (clazz == Integer.class) {
                    try {
                        return Optional.of(clazz.cast(Integer.valueOf(raw)));
                    } catch (NumberFormatException e) {
                        ClassCastException failure = new ClassCastException(e.getMessage());
                        failure.initCause(e);
                        throw failure;
                    }
                }
                if (clazz == Boolean.class) {
                    return Optional.of(clazz.cast(Boolean.valueOf(raw)));
                }
                throw new ClassCastException("Unsupported configuration type without provider: " + clazz.getName());
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
    }

    /** Configures assembly of a {@link Launcher}. */
    public static final class Builder {

        private final ClassLoader loader;
        private final Map<String, String> overrides = new LinkedHashMap<>();
        private final List<ExecutableSpecification> specifications = new ArrayList<>();
        private final List<Node> features = new ArrayList<>();
        private final List<EventListener> listeners = new ArrayList<>();
        private Predicate<Node> selection = node -> true;
        private boolean discover = true;
        private @Nullable Configuration configuration;
        private @Nullable ObjectContainer objects;
        private @Nullable ExpressionEngine expressionEngine;

        private Builder(ClassLoader loader) {
            this.loader = Objects.requireNonNull(loader, "loader");
        }

        /**
         * Adds highest-precedence configuration entries.
         *
         * @param overrides configuration key/value overrides
         * @return this builder
         */
        public Builder overrides(Map<String, String> overrides) {
            this.overrides.putAll(Objects.requireNonNull(overrides, "overrides"));
            return this;
        }

        /**
         * Adds explicit specifications instead of (or in addition to) classpath discovery.
         *
         * @param specifications specifications to run
         * @return this builder
         */
        public Builder specifications(Iterable<? extends ExecutableSpecification> specifications) {
            for (ExecutableSpecification spec : specifications) {
                this.specifications.add(Objects.requireNonNull(spec, "specification"));
            }
            return this;
        }

        /**
         * Adds pre-built feature trees to run.
         *
         * @param features pre-built feature nodes
         * @return this builder
         */
        public Builder features(Iterable<? extends Node> features) {
            for (Node feature : features) {
                this.features.add(Objects.requireNonNull(feature, "feature"));
            }
            return this;
        }

        /**
         * Controls whether {@link ServiceLoader} discovers {@link ExecutableSpecification}s automatically.
         *
         * @param discover {@code true} (default) to discover specifications
         * @return this builder
         */
        public Builder discover(boolean discover) {
            this.discover = discover;
            return this;
        }

        /**
         * Filters nodes selected for execution.
         *
         * @param selection node predicate
         * @return this builder
         */
        public Builder select(Predicate<Node> selection) {
            this.selection = Objects.requireNonNull(selection, "selection");
            return this;
        }

        /**
         * Attaches an {@link EventListener} to the run.
         *
         * @param listener event listener
         * @return this builder
         */
        public Builder listener(EventListener listener) {
            this.listeners.add(Objects.requireNonNull(listener, "listener"));
            return this;
        }

        /**
         * Overrides the {@link Configuration} instead of loading via {@link ConfigurationProvider}.
         *
         * @param configuration configuration instance
         * @return this builder
         */
        public Builder configuration(Configuration configuration) {
            this.configuration = Objects.requireNonNull(configuration, "configuration");
            return this;
        }

        /**
         * Overrides the {@link ObjectContainer} instead of loading via {@link ObjectContainerProvider}.
         *
         * @param objects object container instance
         * @return this builder
         */
        public Builder objects(ObjectContainer objects) {
            this.objects = Objects.requireNonNull(objects, "objects");
            return this;
        }

        /**
         * Overrides the {@link ExpressionEngine} instead of loading via {@link ExpressionEngineProvider}.
         *
         * @param expressionEngine expression engine instance
         * @return this builder
         */
        public Builder expressionEngine(ExpressionEngine expressionEngine) {
            this.expressionEngine = Objects.requireNonNull(expressionEngine, "expressionEngine");
            return this;
        }

        /**
         * Assembles the configured {@link Launcher}.
         *
         * @return assembled launcher
         */
        public Launcher build() {
            Configuration resolvedConfig = configuration != null
                    ? configuration
                    : resolveConfiguration(loader, overrides);
            ObjectContainer resolvedObjects = objects != null
                    ? objects
                    : resolveObjectContainer(resolvedConfig, loader);
            resolvedObjects.addInstance(Configuration.class, resolvedConfig);

            ExpressionEngine resolvedEngine = expressionEngine != null
                    ? expressionEngine
                    : resolveExpressionEngine(resolvedConfig, loader);
            boolean restricted = resolvedConfig.get(RESTRICTED_KEY, Boolean.class).orElse(false);
            ExpressionContext baseContext = new ConfigurationExpressionContext(resolvedConfig, restricted);
            DefaultInterpolator interpolator = DefaultInterpolator.of(ValueSyntax.DEFAULT, resolvedEngine);
            InterpolatingResolvers resolvers = new InterpolatingResolvers(interpolator, baseContext);

            int configuredParallelism = resolvedConfig.get(PARALLELISM_KEY, Integer.class).orElse(0);
            if (configuredParallelism < 0) {
                throw new IllegalArgumentException(PARALLELISM_KEY + " must not be negative: " + configuredParallelism);
            }
            int engineParallelism = configuredParallelism > 0
                    ? configuredParallelism
                    : Runtime.getRuntime().availableProcessors();
            DefaultEngine engine = new DefaultEngine(resolvers, engineParallelism, Clock.systemUTC());

            List<EventListener> allListeners = new ArrayList<>();
            for (ReporterFactory factory : ServiceLoader.load(ReporterFactory.class, loader)) {
                factory.create(resolvedConfig).ifPresent(allListeners::add);
            }
            allListeners.addAll(listeners);

            Optional<String> queryText = resolvedConfig.get(QUERY_KEY, String.class)
                    .map(String::trim)
                    .filter(value -> !value.isEmpty());
            Predicate<Node> effectiveSelection = selection;
            if (queryText.isPresent()) {
                QueryExpression query = Queries.parse(queryText.get());
                Launcher unfiltered = newLauncherBuilder(engine, resolvedObjects, resolvers,
                        configuredParallelism, selection, List.of()).build();
                Set<String> matchingIds = NodeQueryFilter.matchingIds(unfiltered.plan(), query);
                effectiveSelection = selection.and(node -> matchingIds.contains(node.descriptor().id()));
            }
            return newLauncherBuilder(engine, resolvedObjects, resolvers,
                    configuredParallelism, effectiveSelection, allListeners).build();
        }

        private Launcher.Builder newLauncherBuilder(DefaultEngine engine, ObjectContainer resolvedObjects,
                                                    InterpolatingResolvers resolvers, int configuredParallelism,
                                                    Predicate<Node> nodeSelection, List<EventListener> runListeners) {
            Launcher.Builder launcher = Launcher.builder(engine, resolvedObjects, resolvers)
                    .parallelism(configuredParallelism)
                    .select(nodeSelection);
            if (discover) {
                launcher.discover(loader);
            }
            if (!specifications.isEmpty()) {
                launcher.specifications(specifications);
            }
            if (!features.isEmpty()) {
                launcher.features(features);
            }
            for (EventListener listener : runListeners) {
                launcher.listener(listener);
            }
            return launcher;
        }
    }

    private record ConfigurationExpressionContext(Configuration configuration, boolean restricted)
            implements ExpressionContext {

        @Override
        public Optional<Object> variable(String name) {
            return configuration.get(name, String.class).map(value -> (Object) value);
        }

        @Override
        public Optional<Object> bean(String name) {
            return Optional.empty();
        }
    }
}
