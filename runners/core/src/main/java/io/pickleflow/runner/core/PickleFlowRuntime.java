package io.pickleflow.runner.core;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Engine;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.runtime.DefaultEngine;
import io.pickleflow.runtime.InterpolatingResolvers;
import io.pickleflow.runtime.Launcher;
import io.pickleflow.runtime.ResolverFactory;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Shared bootstrap assembling a configured {@link Launcher} from {@link java.util.ServiceLoader}-discovered
 * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, {@link ExpressionEngineProvider}, and
 * {@link ObserverProvider} implementations.
 */
public final class PickleFlowRuntime {

    /** Configuration key for execution parallelism ({@code 0} lets the engine choose). */
    public static final String PARALLELISM_KEY = "pickleflow.parallelism";
    /** Configuration key holding a PickleFlow Query Language filter expression. */
    public static final String QUERY_KEY = "pickleflow.query";
    /** Configuration key selecting an expression engine by name or class name. */
    public static final String EXPRESSION_ENGINE_KEY = "pickleflow.expression.engine";
    /** Configuration key configuring the compiled/parsed expression cache size per engine. */
    public static final String EXPRESSION_CACHE_SIZE_KEY = "pickleflow.expression.cache-size";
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

    /**
     * Builds the discovery-time execution tree using {@link ServiceLoader}-discovered specifications without booting
     * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, {@link ExpressionEngineProvider}, or reporters.
     *
     * @param loader    class loader for specification and property discovery
     * @param overrides explicit configuration overrides (checked for {@value #QUERY_KEY})
     * @param selection node filter predicate
     * @return assembled and query-filtered {@code RUN} container plan
     */
    public static Container discoverPlan(ClassLoader loader, Map<String, String> overrides,
                                         Predicate<Node> selection) {
        return discoverPlan(loader, overrides, selection, null, true);
    }

    /**
     * Builds the discovery-time execution tree for explicit {@code specifications} without booting
     * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, {@link ExpressionEngineProvider}, or reporters.
     *
     * @param loader         class loader for feature/dialect/property discovery
     * @param overrides      explicit configuration overrides (checked for {@value #QUERY_KEY})
     * @param selection      node filter predicate
     * @param specifications explicit specifications to plan
     * @return assembled and query-filtered {@code RUN} container plan
     */
    public static Container discoverPlan(ClassLoader loader, Map<String, String> overrides,
                                         Predicate<Node> selection,
                                         Iterable<? extends ExecutableSpecification> specifications) {
        Objects.requireNonNull(specifications, "specifications");
        return discoverPlan(loader, overrides, selection, specifications, false);
    }

    /**
     * Creates the resolver factory for the configured placeholder/expression syntax and expression engine, without
     * constructing a runner. Discovery uses it to resolve the display names of nodes before the run starts.
     *
     * @param loader    class loader for configuration and expression provider discovery
     * @param overrides explicit configuration overrides
     * @return a resolver factory for paths from a run node to a node
     */
    public static ResolverFactory resolverFactory(ClassLoader loader, Map<String, String> overrides) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");
        Configuration configuration = resolveConfiguration(loader, overrides);
        ExpressionEngine engine = resolveExpressionEngine(configuration, loader);
        boolean restricted = configuration.get(RESTRICTED_KEY, Boolean.class).orElse(true);
        return new InterpolatingResolvers(DefaultInterpolator.of(ValueSyntax.DEFAULT, engine),
                new ConfigurationExpressionContext(configuration, restricted), configuration);
    }

    private static Container discoverPlan(ClassLoader loader, Map<String, String> overrides,
                                          Predicate<Node> selection,
                                          @Nullable Iterable<? extends ExecutableSpecification> specifications,
                                          boolean useServiceLoader) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");
        Objects.requireNonNull(selection, "selection");

        Launcher.Builder launcher = Launcher.builder(NOOP_ENGINE, NOOP_CONTAINER, NOOP_RESOLVERS)
                .select(selection);
        if (useServiceLoader) {
            launcher.discover(loader);
        } else if (specifications != null) {
            launcher.specifications(specifications);
        }
        Container plan = launcher.build().plan();

        Optional<String> queryText = resolveQueryText(loader, overrides);
        if (queryText.isEmpty()) {
            return plan;
        }
        QueryExpression query = Queries.parse(queryText.get());
        Set<String> matchingIds = NodeQueryFilter.matchingIds(plan, query);
        return pruneToIds(plan, matchingIds);
    }

    private static Container pruneToIds(Container runPlan, Set<String> matchingIds) {
        List<Node> keptFeatures = new ArrayList<>();
        for (Node child : runPlan.children()) {
            Node kept = pruneNode(child, matchingIds);
            if (kept != null) {
                keptFeatures.add(kept);
            }
        }
        return new Container(runPlan.descriptor(), runPlan.parallelism(), runPlan.onChildFailure(),
                runPlan.policies(), runPlan.arounds(), runPlan.constraints(), keptFeatures);
    }

    private static @Nullable Node pruneNode(Node node, Set<String> matchingIds) {
        if (matchingIds.contains(node.descriptor().id())) {
            return node;
        }
        if (node instanceof Container container) {
            List<Node> kept = new ArrayList<>();
            for (Node child : container.children()) {
                Node selected = pruneNode(child, matchingIds);
                if (selected != null) {
                    kept.add(selected);
                }
            }
            if (!kept.isEmpty()) {
                return new Container(container.descriptor(), container.parallelism(), container.onChildFailure(),
                        container.policies(), container.arounds(), container.constraints(), kept);
            }
        }
        return null;
    }

    private static Optional<String> resolveQueryText(ClassLoader loader, Map<String, String> overrides) {
        if (overrides.containsKey(QUERY_KEY)) {
            return nonBlank(overrides.get(QUERY_KEY));
        }
        String systemProperty = System.getProperty(QUERY_KEY);
        if (systemProperty != null) {
            return nonBlank(systemProperty);
        }
        Optional<String> fromPickleflow = readClasspathProperty(loader, "pickleflow.properties", QUERY_KEY);
        if (fromPickleflow.isPresent()) {
            return nonBlank(fromPickleflow.get());
        }
        Optional<String> fromJunit = readClasspathProperty(loader, "junit-platform.properties", QUERY_KEY);
        return fromJunit.flatMap(PickleFlowRuntime::nonBlank);
    }

    private static Optional<String> nonBlank(@Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? Optional.empty() : Optional.of(trimmed);
    }

    private static Optional<String> readClasspathProperty(ClassLoader loader, String resource, String key) {
        try {
            String found = null;
            Enumeration<URL> urls = loader.getResources(resource);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                Properties props = new Properties();
                try (InputStream in = url.openStream();
                     InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    props.load(reader);
                }
                String value = props.getProperty(key);
                if (value != null) {
                    found = value;
                }
            }
            return Optional.ofNullable(found);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed reading classpath properties '" + resource + "'", e);
        }
    }

    private static final Engine NOOP_ENGINE = (root, lifetime, listener) ->
            new Result(Status.PASSED, null, Duration.ZERO);

    private static final Resolver NOOP_RESOLVER = new Resolver() {
        @Override
        public String text(String raw) {
            return raw;
        }

        @Override
        public Object value(String raw) {
            return raw;
        }
    };

    private static final ResolverFactory NOOP_RESOLVERS = path -> NOOP_RESOLVER;

    private static final Lifetime NOOP_LIFETIME = new Lifetime() {
        @Override
        public <T> T getInstance(Class<T> type) {
            throw new NoSuchElementException(type.getName());
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {}

        @Override
        public void onClose(AutoCloseable resource) {
            // discovery never runs a scope, so nothing is handed over to close
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            return Optional.empty();
        }

        @Override
        public Lifetime open(String scope) {
            return this;
        }

        @Override
        public void close() {}
    };

    private static final ObjectContainer NOOP_CONTAINER = new ObjectContainer() {
        @Override
        public void addClass(Class<?> glueClass) {}

        @Override
        public <T> void addInstance(Class<T> type, T instance) {}

        @Override
        public Lifetime open(String scope) {
            return NOOP_LIFETIME;
        }
    };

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
        Optional<String> requested = configuration.get(EXPRESSION_ENGINE_KEY, String.class)
                .map(String::trim)
                .filter(value -> !value.isEmpty());
        if (requested.isPresent()) {
            String target = requested.get();
            Optional<ExpressionEngineProvider> matchingProvider = ServiceLoader
                    .load(ExpressionEngineProvider.class, loader)
                    .stream()
                    .map(ServiceLoader.Provider::get)
                    .filter(provider -> provider.name().equalsIgnoreCase(target)
                            || provider.getClass().getName().equals(target))
                    .max(Comparator.comparingInt(ExpressionEngineProvider::priority));
            if (matchingProvider.isPresent()) {
                return matchingProvider.get().create(configuration, loader);
            }
            Optional<ExpressionEngine> matchingEngine = ServiceLoader.load(ExpressionEngine.class, loader)
                    .stream()
                    .map(ServiceLoader.Provider::get)
                    .filter(engine -> matchesEngineName(engine, target))
                    .findFirst();
            if (matchingEngine.isPresent()) {
                return matchingEngine.get();
            }
            throw new IllegalStateException("No ExpressionEngine matching " + EXPRESSION_ENGINE_KEY
                    + "='" + target + "' found on classpath");
        }
        return ServiceLoader.load(ExpressionEngineProvider.class, loader)
                .stream()
                .map(ServiceLoader.Provider::get)
                .max(Comparator.comparingInt(ExpressionEngineProvider::priority))
                .map(provider -> provider.create(configuration, loader))
                .or(() -> ServiceLoader.load(ExpressionEngine.class, loader).findFirst())
                .orElse(null);
    }

    private static boolean matchesEngineName(ExpressionEngine engine, String target) {
        Class<?> type = engine.getClass();
        String simple = type.getSimpleName();
        if (type.getName().equals(target) || simple.equalsIgnoreCase(target)) {
            return true;
        }
        String suffix = "ExpressionEngine";
        if (simple.endsWith(suffix) && simple.length() > suffix.length()) {
            String shortName = simple.substring(0, simple.length() - suffix.length());
            return shortName.equalsIgnoreCase(target);
        }
        return false;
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
                if (clazz == Long.class) {
                    try {
                        return Optional.of(clazz.cast(Long.valueOf(raw)));
                    } catch (NumberFormatException e) {
                        ClassCastException failure = new ClassCastException(e.getMessage());
                        failure.initCause(e);
                        throw failure;
                    }
                }
                if (clazz == Double.class) {
                    try {
                        return Optional.of(clazz.cast(Double.valueOf(raw)));
                    } catch (NumberFormatException e) {
                        ClassCastException failure = new ClassCastException(e.getMessage());
                        failure.initCause(e);
                        throw failure;
                    }
                }
                if (clazz == Boolean.class) {
                    return Optional.of(clazz.cast(Boolean.valueOf(raw)));
                }
                if (clazz == Duration.class) {
                    try {
                        return Optional.of(clazz.cast(Duration.parse(raw)));
                    } catch (DateTimeParseException e) {
                        ClassCastException failure = new ClassCastException(e.getMessage());
                        failure.initCause(e);
                        throw failure;
                    }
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
        private boolean applyQuery = true;
        private @Nullable Configuration configuration;
        private @Nullable ObjectContainer objects;
        private @Nullable ExpressionEngine expressionEngine;
        private ValueSyntax valueSyntax = ValueSyntax.DEFAULT;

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
         * Controls whether {@value PickleFlowRuntime#QUERY_KEY} filtering is evaluated during {@link #build()}.
         *
         * @param applyQuery {@code true} (default) to evaluate configured query expressions
         * @return this builder
         */
        public Builder applyQuery(boolean applyQuery) {
            this.applyQuery = applyQuery;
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
         * Configures the placeholder and expression {@link ValueSyntax} used by {@link DefaultInterpolator} and
         * {@link Launcher}.
         *
         * @param valueSyntax placeholder and expression syntax
         * @return this builder
         */
        public Builder valueSyntax(ValueSyntax valueSyntax) {
            this.valueSyntax = Objects.requireNonNull(valueSyntax, "valueSyntax");
            return this;
        }

        /**
         * Assembles the configured {@link Launcher}.
         *
         * @return assembled launcher
         */
        public Launcher build() {
            boolean ownsConfig = configuration == null;
            Configuration resolvedConfig = configuration != null
                    ? configuration
                    : resolveConfiguration(loader, overrides);
            try {
                ObjectContainer resolvedObjects = objects != null
                        ? objects
                        : resolveObjectContainer(resolvedConfig, loader);
                resolvedObjects.addInstance(Configuration.class, resolvedConfig);

                ExpressionEngine resolvedEngine = expressionEngine != null
                        ? expressionEngine
                        : resolveExpressionEngine(resolvedConfig, loader);
                boolean restricted = resolvedConfig.get(RESTRICTED_KEY, Boolean.class).orElse(true);
                ExpressionContext baseContext = new ConfigurationExpressionContext(resolvedConfig, restricted);
                DefaultInterpolator interpolator = DefaultInterpolator.of(valueSyntax, resolvedEngine);
                InterpolatingResolvers resolvers = new InterpolatingResolvers(interpolator, baseContext,
                        resolvedConfig);

                int configuredParallelism = resolvedConfig.get(PARALLELISM_KEY, Integer.class).orElse(0);
                if (configuredParallelism < 0) {
                    throw new IllegalArgumentException(
                            PARALLELISM_KEY + " must not be negative: " + configuredParallelism);
                }
                int engineParallelism = configuredParallelism > 0
                        ? configuredParallelism
                        : Runtime.getRuntime().availableProcessors();
                DefaultEngine engine = new DefaultEngine(resolvers, engineParallelism, Clock.systemUTC());

                List<Function<Lifetime, ? extends @Nullable EventListener>> allObservers = new ArrayList<>();
                ServiceLoader.load(ObserverProvider.class, loader).stream()
                        .map(ServiceLoader.Provider::get)
                        .sorted(Comparator.comparingInt(ObserverProvider::order))
                        .forEach(provider -> allObservers.addAll(provider.observers(resolvedConfig, loader)));

                Predicate<Node> effectiveSelection = selection;
                if (applyQuery) {
                    Optional<String> queryText = resolvedConfig.get(QUERY_KEY, String.class)
                            .map(String::trim)
                            .filter(value -> !value.isEmpty());
                    if (queryText.isPresent()) {
                        QueryExpression query = Queries.parse(queryText.get());
                        Launcher unfiltered = newLauncherBuilder(engine, resolvedObjects, resolvers,
                                configuredParallelism, selection, List.of(), List.of()).build();
                        Set<String> matchingIds = NodeQueryFilter.matchingIds(unfiltered.plan(), query);
                        effectiveSelection = node -> matchingIds.contains(node.descriptor().id());
                    }
                }
                return newLauncherBuilder(engine, resolvedObjects, resolvers,
                        configuredParallelism, effectiveSelection, listeners, allObservers).build();
            } catch (RuntimeException | Error e) {
                if (ownsConfig && resolvedConfig instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (VirtualMachineError closing) {
                        throw closing;
                    } catch (Throwable closing) {
                        suppress(e, closing);
                    }
                }
                throw e;
            }
        }

        @SuppressWarnings("ReferenceEquality") // addSuppressed rejects the exact same throwable instance
        private static void suppress(Throwable into, Throwable suppressed) {
            if (into != suppressed) {
                into.addSuppressed(suppressed);
            }
        }

        private Launcher.Builder newLauncherBuilder(DefaultEngine engine, ObjectContainer resolvedObjects,
                                                    InterpolatingResolvers resolvers, int configuredParallelism,
                                                    Predicate<Node> nodeSelection, List<EventListener> runListeners,
                                                    List<Function<Lifetime, ? extends @Nullable EventListener>> runObservers) {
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
            for (Function<Lifetime, ? extends @Nullable EventListener> observer : runObservers) {
                launcher.observer(observer);
            }
            return launcher;
        }
    }

    private record ConfigurationExpressionContext(Configuration configuration, boolean restricted)
            implements ExpressionContext {

        @Override
        public Optional<Object> variable(String name) {
            return configuration.get(name, String.class).map(value -> value);
        }

        @Override
        public Optional<Object> bean(String name) {
            return Optional.empty();
        }
    }
}
