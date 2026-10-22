package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.api.ConfigurationSource;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.query.Queries;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Specification;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;
import io.pickleflow.platform.api.TestNode;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.SpecificationEvent;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Default {@link Specification.Builder} implementation resolving multi-source configurations, Extended Gherkin
 * features, placeholder interpolation, query filters, and {@link GlueProvider} services into a runnable
 * {@link DefaultSuite}.
 */
public final class DefaultSpecificationBuilder implements Specification.Builder {

    private record OrderedMiddleware(int order, Middleware middleware) {}

    private sealed interface ConfigEntry permits ConfigUriEntry, ConfigInstanceEntry {}

    private record ConfigUriEntry(String uri) implements ConfigEntry {}

    private record ConfigInstanceEntry(Configuration configuration) implements ConfigEntry {}

    private String name;
    private final List<String> featureUris = new ArrayList<>();
    private final List<Feature> parsedFeatures = new ArrayList<>();
    private final List<ConfigEntry> configEntries = new ArrayList<>();
    private final List<String> whereQueries = new ArrayList<>();
    private Group.Strategy strategy = Group.Strategy.SERIAL;
    private int concurrency = 1;
    private final List<OrderedMiddleware> aroundMiddlewares = new ArrayList<>();
    private final List<OrderedMiddleware> workerMiddlewares = new ArrayList<>();
    private final List<OrderedMiddleware> childMiddlewares = new ArrayList<>();
    private @Nullable ObjectFactory objects;
    private @Nullable EventPublisher events;
    private final List<GlueDefinition> glueDefinitions = new ArrayList<>();
    private @Nullable ClassLoader classLoader;

    /**
     * Creates a new builder with the supplied root suite name.
     *
     * @param name display name of the root suite
     */
    public DefaultSpecificationBuilder(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    @Override
    public DefaultSpecificationBuilder name(String name) {
        this.name = Objects.requireNonNull(name, "name");
        return this;
    }

    @Override
    public DefaultSpecificationBuilder features(String... uris) {
        Objects.requireNonNull(uris, "uris");
        for (String uri : uris) {
            featureUris.add(Objects.requireNonNull(uri, "uri"));
        }
        return this;
    }

    /**
     * Appends pre-parsed {@link Feature} models directly.
     *
     * @param features parsed feature models
     * @return this builder
     */
    public DefaultSpecificationBuilder features(List<Feature> features) {
        Objects.requireNonNull(features, "features");
        for (Feature feature : features) {
            parsedFeatures.add(Objects.requireNonNull(feature, "feature"));
        }
        return this;
    }

    @Override
    public DefaultSpecificationBuilder config(String... uris) {
        Objects.requireNonNull(uris, "uris");
        for (String uri : uris) {
            configEntries.add(new ConfigUriEntry(Objects.requireNonNull(uri, "uri")));
        }
        return this;
    }

    @Override
    public DefaultSpecificationBuilder config(Configuration configuration) {
        configEntries.add(new ConfigInstanceEntry(Objects.requireNonNull(configuration, "configuration")));
        return this;
    }

    @Override
    public DefaultSpecificationBuilder where(String query) {
        whereQueries.add(Objects.requireNonNull(query, "query"));
        return this;
    }

    @Override
    public DefaultSpecificationBuilder serial() {
        this.strategy = Group.Strategy.SERIAL;
        this.concurrency = 1;
        return this;
    }

    @Override
    public DefaultSpecificationBuilder parallel() {
        this.strategy = Group.Strategy.PARALLEL;
        this.concurrency = 0;
        return this;
    }

    @Override
    public DefaultSpecificationBuilder pool(int maxConcurrency) {
        if (maxConcurrency <= 0) {
            throw new IllegalArgumentException("maxConcurrency must be positive: " + maxConcurrency);
        }
        this.strategy = Group.Strategy.POOL;
        this.concurrency = maxConcurrency;
        return this;
    }

    @Override
    public DefaultSpecificationBuilder around(int order, Middleware middleware) {
        aroundMiddlewares.add(new OrderedMiddleware(order, Objects.requireNonNull(middleware, "middleware")));
        return this;
    }

    @Override
    public DefaultSpecificationBuilder aroundWorker(int order, Middleware middleware) {
        workerMiddlewares.add(new OrderedMiddleware(order, Objects.requireNonNull(middleware, "middleware")));
        return this;
    }

    @Override
    public DefaultSpecificationBuilder aroundEach(int order, Middleware middleware) {
        childMiddlewares.add(new OrderedMiddleware(order, Objects.requireNonNull(middleware, "middleware")));
        return this;
    }

    @Override
    public DefaultSpecificationBuilder objects(ObjectFactory objects) {
        this.objects = Objects.requireNonNull(objects, "objects");
        return this;
    }

    @Override
    public DefaultSpecificationBuilder events(EventPublisher events) {
        this.events = Objects.requireNonNull(events, "events");
        return this;
    }

    /**
     * Adds an explicit {@link GlueDefinition} instead of discovering {@link GlueProvider} services.
     *
     * @param definition compiled or programmatic glue definition
     * @return this builder
     */
    public DefaultSpecificationBuilder glue(GlueDefinition definition) {
        glueDefinitions.add(Objects.requireNonNull(definition, "definition"));
        return this;
    }

    /**
     * Adds an explicit {@link GlueProvider} instead of discovering providers via {@link ServiceLoader}.
     *
     * @param provider compiled or custom glue provider
     * @return this builder
     */
    public DefaultSpecificationBuilder glue(GlueProvider provider) {
        glueDefinitions.add(Objects.requireNonNull(provider, "provider").definition());
        return this;
    }

    @Override
    public DefaultSpecificationBuilder classLoader(ClassLoader classLoader) {
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
        return this;
    }

    @Override
    public DefaultSuite buildSuite() {
        ClassLoader resolvedCl = resolveClassLoader(classLoader);
        Configuration resolvedConfig = resolveConfiguration(resolvedCl);

        List<Feature> allFeatures = new ArrayList<>(parsedFeatures);
        if (!featureUris.isEmpty()) {
            allFeatures.addAll(FeatureLoader.load(resolvedCl, featureUris));
        } else if (allFeatures.isEmpty()) {
            List<String> configuredUris = resolvedConfig.getList("pickleflow.features", String.class);
            if (!configuredUris.isEmpty()) {
                allFeatures.addAll(FeatureLoader.load(resolvedCl, configuredUris));
            }
        }

        List<Feature> interpolatedFeatures = interpolateFeatures(allFeatures, resolvedConfig);

        List<String> effectiveQueries = new ArrayList<>(whereQueries);
        resolvedConfig.get("pickleflow.where", String.class)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .ifPresent(effectiveQueries::add);

        List<Feature> selectedFeatures = interpolatedFeatures;
        for (String query : effectiveQueries) {
            selectedFeatures = Queries.filterFeatures(selectedFeatures, query);
        }
        List<Feature> finalFeatures = selectedFeatures.isEmpty() ? List.of() : List.copyOf(selectedFeatures);

        Group.Strategy effectiveStrategy = strategy;
        int effectiveConcurrency = concurrency;
        Optional<String> strategyOpt = resolvedConfig.get("pickleflow.strategy", String.class)
                .map(String::trim)
                .filter(s -> !s.isEmpty());
        if (strategyOpt.isPresent()) {
            effectiveStrategy = switch (strategyOpt.get().toUpperCase(Locale.ROOT)) {
                case "SERIAL" -> Group.Strategy.SERIAL;
                case "PARALLEL" -> Group.Strategy.PARALLEL;
                case "POOL" -> Group.Strategy.POOL;
                default -> throw new IllegalArgumentException(
                        "Unsupported pickleflow.strategy: " + strategyOpt.get());
            };
            if (effectiveStrategy == Group.Strategy.SERIAL) {
                effectiveConcurrency = 1;
            } else if (effectiveStrategy == Group.Strategy.PARALLEL) {
                effectiveConcurrency = 0;
            } else if (effectiveConcurrency <= 0) {
                effectiveConcurrency = 4;
            }
        }
        Optional<Integer> concurrencyOpt = resolvedConfig.get("pickleflow.concurrency", Integer.class);
        if (concurrencyOpt.isPresent()) {
            int value = concurrencyOpt.get();
            if (value <= 0) {
                throw new IllegalArgumentException("pickleflow.concurrency must be positive: " + value);
            }
            effectiveConcurrency = value;
            if (effectiveStrategy != Group.Strategy.SERIAL) {
                effectiveStrategy = Group.Strategy.POOL;
            }
        }

        GlueDefinition mergedGlue = resolveGlue(resolvedCl);
        GherkinSuiteAssembler assembler = new GherkinSuiteAssembler(mergedGlue);

        SuiteFactory factory = new DefaultSuiteFactory();
        Suite suite = switch (effectiveStrategy) {
            case SERIAL -> factory.serial(name);
            case PARALLEL -> factory.parallel(name);
            case POOL -> factory.pool(name, effectiveConcurrency);
        };
        suite = ((DefaultSuite) suite).withMetadata(new NodeMetadata(
                NodeMetadata.Kind.SUITE,
                NodeMetadata.executionModeFor(((DefaultSuite) suite).maxConcurrency()),
                null,
                null,
                0,
                Set.of()));

        String suiteName = name;
        @Nullable ObjectFactory customObjects = objects;
        @Nullable EventPublisher customEvents = events;
        suite = suite.around(Integer.MIN_VALUE, (ctx, next) -> {
            @Nullable ObjectFactory ownedScope = customObjects != null ? customObjects.openScope() : null;
            Context effectiveCtx = new DefaultContext(
                    ctx.name(),
                    resolvedConfig,
                    ownedScope != null ? ownedScope : ctx.objects(),
                    ctx.expressions(),
                    customEvents != null ? customEvents : ctx.events());
            Instant started = Instant.now();
            effectiveCtx.events().publish(
                    new SpecificationEvent.SuiteStarted(started, suiteName, finalFeatures));
            @Nullable Throwable failure = null;
            try {
                next.proceed(effectiveCtx);
            } catch (Throwable err) {
                failure = err;
                throw err;
            } finally {
                try {
                    Instant ended = Instant.now();
                    Status status = ExecutionOutcomes.classifyFailure(failure);
                    effectiveCtx.events().publish(new SpecificationEvent.SuiteFinished(
                            ended, suiteName, finalFeatures, status, Duration.between(started, ended), failure));
                } finally {
                    if (ownedScope != null) {
                        ownedScope.close();
                    }
                }
            }
        });

        for (OrderedMiddleware mw : aroundMiddlewares) {
            suite = suite.around(mw.order(), mw.middleware());
        }
        for (OrderedMiddleware mw : workerMiddlewares) {
            suite = suite.aroundWorker(mw.order(), mw.middleware());
        }
        for (OrderedMiddleware mw : childMiddlewares) {
            suite = suite.aroundEach(mw.order(), mw.middleware());
        }

        suite = assembler.wrapSuite(suite, finalFeatures);
        for (Suite featureSuite : assembler.buildFeatureSuites(
                finalFeatures, factory, effectiveStrategy, effectiveConcurrency)) {
            suite = suite.add(featureSuite);
        }
        return (DefaultSuite) suite;
    }

    private Configuration resolveConfiguration(ClassLoader resolvedCl) {
        List<ConfigurationSource> sources = new ArrayList<>();
        for (ConfigurationSource source : ServiceLoader.load(ConfigurationSource.class, resolvedCl)) {
            sources.add(source);
        }
        List<Configuration> layers = new ArrayList<>(configEntries.size());
        for (int i = configEntries.size() - 1; i >= 0; i--) {
            ConfigEntry entry = configEntries.get(i);
            switch (entry) {
                case ConfigInstanceEntry inst -> layers.add(inst.configuration());
                case ConfigUriEntry uriEntry -> layers.add(loadFromUri(resolvedCl, sources, uriEntry.uri()));
            }
        }
        Configuration specConfig = Configuration.composite(layers);
        @Nullable Configuration override = PlatformConfigurationContext.currentOverride();
        return override != null ? override.withFallback(specConfig) : specConfig;
    }

    private static Configuration loadFromUri(
            ClassLoader resolvedCl,
            List<ConfigurationSource> sources,
            String rawUri) {
        URI uri = parseConfigUri(rawUri);
        for (ConfigurationSource source : sources) {
            if (source.accepts(uri)) {
                if (source instanceof PropertiesConfigurationSource) {
                    return new PropertiesConfigurationSource(resolvedCl).get(uri);
                }
                return source.get(uri);
            }
        }
        return PropertiesConfiguration.load(resolvedCl, List.of(rawUri));
    }

    private static URI parseConfigUri(String rawUri) {
        try {
            return URI.create(rawUri);
        } catch (IllegalArgumentException ignored) {
            return Path.of(rawUri).toUri();
        }
    }

    private static List<Feature> interpolateFeatures(List<Feature> features, Configuration config) {
        if (features.isEmpty()) {
            return features;
        }
        ValueSyntax placeholdersOnly = new ValueSyntax(
                ValueSyntax.DEFAULT.placeholder(),
                ValueSyntax.DEFAULT.placeholderDefault(),
                null);
        Interpolator interpolator = DefaultInterpolator.of(placeholdersOnly, null);
        ExpressionContext context = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String key) {
                return config.get(key, String.class).map(value -> (Object) value);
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
        List<Feature> resolved = new ArrayList<>(features.size());
        for (Feature feature : features) {
            resolved.add(interpolator.resolve(feature, context));
        }
        return resolved;
    }

    @Override
    public Stream<TestNode> build() {
        return Stream.of(buildSuite());
    }

    private GlueDefinition resolveGlue(ClassLoader cl) {
        if (!glueDefinitions.isEmpty()) {
            return GlueDefinition.merge(glueDefinitions);
        }
        List<GlueDefinition> loaded = new ArrayList<>();
        for (GlueProvider provider : ServiceLoader.load(GlueProvider.class, cl)) {
            loaded.add(provider.definition());
        }
        if (loaded.isEmpty()) {
            throw new IllegalStateException(
                    "No GlueProvider found via ServiceLoader; ensure pickleflow-processor compiled glue classes or pass glue(...) explicitly");
        }
        return GlueDefinition.merge(loaded);
    }

    private static ClassLoader resolveClassLoader(@Nullable ClassLoader explicit) {
        if (explicit != null) {
            return explicit;
        }
        @Nullable ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            return tccl;
        }
        @Nullable ClassLoader own = DefaultSpecificationBuilder.class.getClassLoader();
        return own != null ? own : ClassLoader.getSystemClassLoader();
    }
}
