package io.github.pickleflow.runner;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Engine;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Shared bootstrap assembling a configured {@link Launcher} from {@link java.util.ServiceLoader}-discovered
 * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, and {@link ObserverProvider} implementations.
 */
public final class PickleFlowRuntime {

    /** Configuration key for execution parallelism ({@code 0} lets the engine choose). */
    public static final String PARALLELISM_KEY = "pickleflow.parallelism";
    /** Configuration key holding a PickleFlow Query Language filter expression. */
    public static final String QUERY_KEY = "pickleflow.query";
    /** Configuration key holding comma- or semicolon-separated {@code <path>[:<line>]} targets. */
    public static final String SELECT_KEY = NodeTargetSelector.SELECT_KEY;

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
     * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, or reporters.
     *
     * @param loader    class loader for specification and property discovery
     * @param overrides explicit configuration overrides (checked for {@value #QUERY_KEY})
     * @param selection node filter predicate
     * @return assembled and query-filtered {@code RUN} container plan
     */
    public static Container discoverPlan(ClassLoader loader, Map<String, String> overrides,
                                         Predicate<Node> selection) {
        return discoverPlan(loader, overrides, selection, null, true, List.of());
    }

    /**
     * Builds the discovery-time execution tree for explicit {@code specifications} without booting
     * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, or reporters.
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
        return discoverPlan(loader, overrides, selection, specifications, false, List.of());
    }

    static Container discoverPlan(ClassLoader loader, Map<String, String> overrides,
                                  Predicate<Node> selection,
                                  @Nullable Iterable<? extends ExecutableSpecification> specifications,
                                  boolean useServiceLoader,
                                  List<NodeTargetSelector.Target> explicitTargets) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(explicitTargets, "explicitTargets");

        Configuration discoveryConfig = RunnerConfigurations.defaults(loader, overrides);
        List<NodeTargetSelector.Target> targets = targets(explicitTargets, discoveryConfig);
        Launcher.Builder launcher = Launcher.builder(NOOP_ENGINE, NOOP_CONTAINER)
                .select(selection)
                .files(files(targets));
        if (useServiceLoader) {
            launcher.discover(loader);
        } else if (specifications != null) {
            launcher.specifications(specifications);
        }
        return narrow(launcher.build(), targets, query(discoveryConfig)).launcher().plan();
    }

    /**
     * A launcher whose plan holds what the selection targets and the query keep.
     *
     * @param launcher the narrowed launcher
     * @param query    the configured query that narrowed it after the targets, if any
     */
    record Selection(Launcher launcher, @Nullable String query) {}

    /**
     * The nodes of {@code specifications}' features that {@code targets} select, found without booting
     * {@link ConfigurationProvider}, {@link ObjectContainerProvider}, or reporters, such as an application context, and
     * building only the files the targets name.
     *
     * @param specifications the specifications whose features are selected, read through the loader of their class
     * @param targets        parsed targets
     * @return the {@code RUN} container plan of what the targets select
     */
    static Container selectedPlan(Iterable<? extends ExecutableSpecification> specifications,
                                  List<NodeTargetSelector.Target> targets) {
        Launcher.Builder launcher = Launcher.builder(NOOP_ENGINE, NOOP_CONTAINER)
                .specifications(specifications)
                .files(files(targets));
        return narrow(launcher.build(), targets, null).launcher().plan();
    }

    /** {@code explicit} when given, else the targets {@value #SELECT_KEY} configures. */
    private static List<NodeTargetSelector.Target> targets(List<NodeTargetSelector.Target> explicit,
                                                           Configuration configuration) {
        if (!explicit.isEmpty()) {
            return List.copyOf(explicit);
        }
        return configuration.get(SELECT_KEY, String.class)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(NodeTargetSelector::parseList)
                .orElse(List.of());
    }

    /** The query {@value #QUERY_KEY} configures, if any. */
    private static @Nullable String query(Configuration configuration) {
        return configuration.get(QUERY_KEY, String.class)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .orElse(null);
    }

    /** The feature files {@code targets} need built: all of them when there are no targets. */
    private static Predicate<Launcher.FeatureFile> files(List<NodeTargetSelector.Target> targets) {
        return targets.isEmpty() ? file -> true : file -> NodeTargetSelector.matchesAny(file, targets);
    }

    /** Narrows {@code launcher}'s plan to {@code targets}, then to {@code query}, without building it again. */
    private static Selection narrow(Launcher launcher, List<NodeTargetSelector.Target> targets,
                                    @Nullable String query) {
        Launcher narrowed = launcher;
        if (!targets.isEmpty()) {
            Set<String> ids = NodeTargetSelector.matchingIds(narrowed.plan(), targets);
            narrowed = narrowed.select(node -> ids.contains(node.descriptor().id()));
        }
        if (query != null) {
            Set<String> ids = NodeQueryFilter.matchingIds(narrowed.plan(), Queries.parse(query));
            narrowed = narrowed.select(node -> ids.contains(node.descriptor().id()));
        }
        return new Selection(narrowed, query);
    }

    private static final Engine NOOP_ENGINE = (root, lifetime, listener) ->
            new Result(Status.PASSED, null, Duration.ZERO);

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
                .orElseGet(() -> RunnerConfigurations.defaults(loader, overrides));
    }

    private static ObjectContainer resolveObjectContainer(Configuration configuration, ClassLoader loader) {
        return ServiceLoader.load(ObjectContainerProvider.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .max(Comparator.comparingInt(ObjectContainerProvider::priority))
                .map(provider -> provider.create(configuration, loader))
                .orElseThrow(() -> new IllegalStateException(
                        "No ObjectContainerProvider found on classpath via ServiceLoader"));
    }

    /** Configures assembly of a {@link Launcher}. */
    public static final class Builder {

        private final ClassLoader loader;
        private final Map<String, String> overrides = new LinkedHashMap<>();
        private final List<ExecutableSpecification> specifications = new ArrayList<>();
        private final List<Node> features = new ArrayList<>();
        private final List<EventListener> listeners = new ArrayList<>();
        private final List<NodeTargetSelector.Target> selectTargets = new ArrayList<>();
        private Predicate<Node> selection = node -> true;
        private boolean discover = true;
        private boolean applyQuery = true;
        private @Nullable Configuration configuration;
        private @Nullable ObjectContainer objects;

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
         * Adds explicit parsed {@code <path>[:<line>]} selection targets, bypassing comma/semicolon splitting of
         * {@value PickleFlowRuntime#SELECT_KEY} when non-empty.
         *
         * @param targets parsed target selectors
         * @return this builder
         */
        public Builder selectTargets(List<NodeTargetSelector.Target> targets) {
            for (NodeTargetSelector.Target target : Objects.requireNonNull(targets, "targets")) {
                this.selectTargets.add(Objects.requireNonNull(target, "target"));
            }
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
         * Assembles the configured {@link Launcher}.
         *
         * @return assembled launcher
         */
        public Launcher build() {
            return assemble().launcher();
        }

        /**
         * Assembles the launcher as {@link #build()} does, with the query that narrowed its plan.
         *
         * @return the launcher and how its plan was selected
         */
        Selection assemble() {
            boolean ownsConfig = configuration == null;
            Configuration resolvedConfig = configuration != null
                    ? configuration
                    : resolveConfiguration(loader, overrides);
            try {
                ObjectContainer resolvedObjects = objects != null
                        ? objects
                        : resolveObjectContainer(resolvedConfig, loader);
                resolvedObjects.addInstance(Configuration.class, resolvedConfig);

                int configuredParallelism = resolvedConfig.get(PARALLELISM_KEY, Integer.class).orElse(0);
                if (configuredParallelism < 0) {
                    throw new IllegalArgumentException(
                            PARALLELISM_KEY + " must not be negative: " + configuredParallelism);
                }
                int engineParallelism = configuredParallelism > 0
                        ? configuredParallelism
                        : Runtime.getRuntime().availableProcessors();
                List<FailureClassifier> classifiers = ServiceLoader.load(FailureClassifier.class, loader).stream()
                        .map(ServiceLoader.Provider::get)
                        .map(FailureClassifier.class::cast)
                        .sorted(Comparator.comparingInt(FailureClassifier::order))
                        .toList();
                DefaultEngine engine = new DefaultEngine(engineParallelism, Clock.systemUTC(), classifiers);

                List<Function<Lifetime, ? extends @Nullable EventListener>> allObservers = new ArrayList<>();
                ServiceLoader.load(ObserverProvider.class, loader).stream()
                        .map(ServiceLoader.Provider::get)
                        .sorted(Comparator.comparingInt(ObserverProvider::order))
                        .forEach(provider -> allObservers.addAll(provider.observers(resolvedConfig, loader)));

                List<NodeTargetSelector.Target> targets = applyQuery
                        ? targets(selectTargets, resolvedConfig)
                        : List.of();
                String query = applyQuery ? query(resolvedConfig) : null;
                Launcher launcher = newLauncherBuilder(engine, resolvedObjects, configuredParallelism,
                        listeners, allObservers)
                        .files(files(targets))
                        .build();
                return narrow(launcher, targets, query);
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
                                                    int configuredParallelism, List<EventListener> runListeners,
                                                    List<Function<Lifetime, ? extends @Nullable EventListener>> runObservers) {
            Launcher.Builder launcher = Launcher.builder(engine, resolvedObjects)
                    .parallelism(configuredParallelism)
                    .select(selection);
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
}
