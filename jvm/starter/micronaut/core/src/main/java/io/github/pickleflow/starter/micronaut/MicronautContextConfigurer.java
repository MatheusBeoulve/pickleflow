package io.github.pickleflow.starter.micronaut;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.micronaut.MicronautConfiguration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.ApplicationContextBuilder;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.env.PropertySource;
import jakarta.inject.Inject;
import jakarta.inject.Scope;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * {@link Configurer} that binds a scoped Micronaut {@link ApplicationContext} to a PickleFlow scope via
 * {@link ConfigurationScope#runIn(Lifetime)}.
 *
 * <p>Contexts with identical {@code (environments, properties, deduceEnvironment)} keys are cached and shared safely
 * across parallel scopes using reference-counted leases, and close when the run ends, or on {@link #clearCache()}.
 * Setting {@link Builder#rebuildContext(boolean)} evicts any existing cached entry (closing it once in-flight scopes
 * finish) and starts a dedicated fresh context closed when the scope ends. Setting {@link Builder#dirtyAfter(boolean)}
 * evicts the cached entry so subsequent scopes start fresh without disturbing concurrent readers. Contexts of
 * different keys start in parallel; scopes needing a context of the same key while it starts wait for it and share
 * it.</p>
 *
 * <p>{@link Configuration} resolves from the scoped Micronaut {@code Environment} first, falling back to the
 * runner's {@link Configuration} for keys not defined in Micronaut.</p>
 */
public final class MicronautContextConfigurer implements ContextConfigurer {

    /** Hands the cache's release to a run: the contexts it keeps for later scopes close when the run ends. */
    private static final AutoCloseable RELEASE_AT_RUN_END = MicronautContextConfigurer::clearCache;
    private static final Object CACHE_LOCK = new Object();
    private static final Map<ContextKey, ContextLease> CONTEXT_CACHE = new LinkedHashMap<>();
    /**
     * The contexts being started, outside {@link #CACHE_LOCK}, to be cached: a scope needing one of them waits for it
     * instead of starting its own, while contexts of other keys start alongside.
     */
    private static final Map<ContextKey, CompletableFuture<Boolean>> STARTING = new HashMap<>();
    /** Counts {@link #clearCache()} calls, so a context that was starting while the cache cleared is not cached. */
    private static long cacheGeneration;

    private final List<String> environments;
    private final Map<String, Object> properties;
    private final boolean deduceEnvironment;
    private final boolean rebuildContext;
    private final boolean dirtyAfter;
    private final List<Consumer<ApplicationContextBuilder>> customizers;
    private final ContextKey key;

    private MicronautContextConfigurer(Builder builder) {
        this.environments = List.copyOf(builder.environments);
        this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(builder.properties));
        this.deduceEnvironment = builder.deduceEnvironment;
        this.rebuildContext = builder.rebuildContext;
        this.dirtyAfter = builder.dirtyAfter;
        this.customizers = List.copyOf(builder.customizers);
        Map<String, String> normalizedProps = new TreeMap<>();
        for (Map.Entry<String, Object> entry : builder.properties.entrySet()) {
            normalizedProps.put(entry.getKey(), String.valueOf(entry.getValue()));
        }
        List<String> sortedEnvs = new ArrayList<>(builder.environments);
        Collections.sort(sortedEnvs);
        this.key = new ContextKey(List.copyOf(sortedEnvs), Map.copyOf(normalizedProps), deduceEnvironment,
                customizers.isEmpty() ? 0 : System.identityHashCode(this));
    }

    /**
     * Starts a builder for a {@link MicronautContextConfigurer}.
     *
     * @return new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Closes and clears all cached Micronaut contexts. Active contexts are evicted and closed automatically once
     * their last active scope exits.
     */
    public static void clearCache() {
        List<ContextLease> evicted;
        synchronized (CACHE_LOCK) {
            evicted = new ArrayList<>(CONTEXT_CACHE.values());
            CONTEXT_CACHE.clear();
            cacheGeneration++;
            for (ContextLease lease : evicted) {
                lease.dirtyOnIdle = true;
            }
        }
        Throwable first = null;
        for (ContextLease lease : evicted) {
            if (claimClose(lease) && lease.context.isRunning()) {
                try {
                    lease.context.close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
        }
        ScopedLifetimeSupport.rethrowIfFailed(first, "Failed clearing Micronaut context cache");
    }

    @Override
    @SuppressWarnings("resource") // bind transfers ownership to the scope
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        // the contexts kept for later scopes of the run close when it ends; handed once per run however often
        scope.onRunEnd(RELEASE_AT_RUN_END);
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = MicronautContextConfigurer.class.getClassLoader();
        }
        bind(scope, acquireLease(loader), null);
    }

    /**
     * Binds a scope to a started context its caller owns, as {@link #configure} binds one it starts: the scope's
     * lifetime takes beans from {@code context}, makes glue that is no bean, and reads {@link Configuration} from the
     * context's environment first. When the lifetime closes, {@code release} runs last, after the scope's beans are
     * destroyed and what the lifetime was handed to close is closed: the context is the caller's to keep or close.
     * Each type the lifetime, or a lifetime it opens, is asked for is first given to {@code checkType}, which fails the
     * request by throwing.
     *
     * @param scope     the scope to bind
     * @param context   a started context, used by this scope until it closes
     * @param checkType what refuses a type the scope may not ask for, throwing
     * @param release   what gives the context back when the scope's lifetime closes
     * @return the lifetime the scope runs in, closed with the scope
     * @throws RuntimeException when binding fails, after running {@code release}
     */
    public static Lifetime bindContext(ConfigurationScope scope, ApplicationContext context,
                                       Consumer<Class<?>> checkType, AutoCloseable release) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(checkType, "checkType");
        Objects.requireNonNull(release, "release");
        return bind(scope, null, new Binding(context, checkType, release));
    }

    private static Lifetime bind(ConfigurationScope scope, @Nullable ContextLease lease, @Nullable Binding binding) {
        ApplicationContext context = lease != null ? lease.context : Objects.requireNonNull(binding).context();
        Lifetime original = scope.lifetime();
        String scopeName = ScopedLifetimeSupport.resolveScopeName(scope.node().descriptor().scope());
        Lifetime rootFallback = unwrapRootFallback(original);
        Lifetime micronautDelegate = null;
        MicronautScopedLifetime scoped = null;
        try {
            Configuration scopedConfig = buildScopedConfiguration(context, rootFallback);
            MicronautObjectContainer container = new MicronautObjectContainer(context, false);
            micronautDelegate = container.open(scopeName);
            scoped = new MicronautScopedLifetime(
                    context, scopedConfig, micronautDelegate, rootFallback, original, null, scopeName, lease,
                    binding != null ? binding.release() : null, binding != null ? binding.checkType() : null);
            scope.runIn(scoped);
            return scoped;
        } catch (RuntimeException | Error e) {
            try {
                if (scoped != null) {
                    // releases the context once: closing it again, as the original lifetime may, does nothing
                    scoped.close();
                } else {
                    if (micronautDelegate != null) {
                        micronautDelegate.close();
                    }
                    if (lease != null) {
                        releaseLease(lease);
                    }
                    if (binding != null) {
                        binding.release().close();
                    }
                }
            } catch (Exception closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    /** A context bound by {@link #bindContext}, and what gives it back. */
    private record Binding(ApplicationContext context, Consumer<Class<?>> checkType, AutoCloseable release) {}

    private static Configuration buildScopedConfiguration(ApplicationContext context, Lifetime rootFallback) {
        Configuration micronautConfig = MicronautConfiguration.of(context.getEnvironment());
        Optional<Configuration> runnerConfig = rootFallback.findInstance(Configuration.class);
        return runnerConfig
                .map(fallback -> ScopedLifetimeSupport.layeredConfiguration(micronautConfig, fallback))
                .orElse(micronautConfig);
    }

    private static Lifetime unwrapRootFallback(Lifetime original) {
        if (original instanceof MicronautScopedLifetime micronautParent) {
            return micronautParent.rootFallback;
        }
        return original;
    }

    private ContextLease acquireLease(ClassLoader loader) {
        if (rebuildContext) {
            ContextLease evicted;
            synchronized (CACHE_LOCK) {
                evicted = CONTEXT_CACHE.remove(key);
                if (evicted != null) {
                    evicted.dirtyOnIdle = true;
                }
            }
            if (evicted != null) {
                closeIfIdle(evicted);
            }
            ApplicationContext fresh = startContext(loader);
            ContextLease isolated = new ContextLease(null, fresh);
            isolated.activeCount = 1;
            isolated.dirtyOnIdle = true;
            return isolated;
        }
        while (true) {
            CompletableFuture<Boolean> pending;
            CompletableFuture<Boolean> announced = null;
            long generation;
            synchronized (CACHE_LOCK) {
                ContextLease existing = CONTEXT_CACHE.get(key);
                if (existing != null && !existing.dirtyOnIdle && existing.context.isRunning()) {
                    existing.activeCount++;
                    if (dirtyAfter) {
                        existing.dirtyOnIdle = true;
                        CONTEXT_CACHE.remove(key);
                    }
                    return existing;
                }
                pending = STARTING.get(key);
                if (pending == null && !dirtyAfter) {
                    announced = new CompletableFuture<>();
                    STARTING.put(key, announced);
                }
                generation = cacheGeneration;
            }
            if (pending != null) {
                // the context this scope would share is starting: take it once it is cached, or start one if not
                awaitStart(pending);
                continue;
            }
            return startLease(loader, announced, generation);
        }
    }

    /**
     * Starts a context outside {@link #CACHE_LOCK}, then leases it, caching it unless it is to close after this scope
     * or the cache was cleared while it started.
     *
     * @param announced  how others needing this context wait for it, if they are to share it
     * @param generation {@link #cacheGeneration} when the start was decided
     */
    private ContextLease startLease(ClassLoader loader, @Nullable CompletableFuture<Boolean> announced,
                                    long generation) {
        ApplicationContext started;
        try {
            started = startContext(loader);
        } catch (RuntimeException | Error e) {
            finishStart(announced);
            throw e;
        }
        synchronized (CACHE_LOCK) {
            boolean cached = !dirtyAfter && generation == cacheGeneration;
            ContextLease created = new ContextLease(cached ? key : null, started);
            created.activeCount = 1;
            created.dirtyOnIdle = !cached;
            if (cached) {
                CONTEXT_CACHE.put(key, created);
            }
            finishStart(announced);
            return created;
        }
    }

    /** Ends an announced start, cached or failed, so those waiting for it look again. */
    private void finishStart(@Nullable CompletableFuture<Boolean> announced) {
        if (announced == null) {
            return;
        }
        synchronized (CACHE_LOCK) {
            STARTING.remove(key, announced);
        }
        announced.complete(Boolean.TRUE);
    }

    private static void awaitStart(CompletableFuture<Boolean> pending) {
        try {
            pending.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for a Micronaut context to start", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("A start waited for completes normally", e);
        }
    }

    private ApplicationContext startContext(ClassLoader loader) {
        ApplicationContextBuilder builder = ApplicationContext.builder()
                .classLoader(loader)
                .deduceEnvironment(deduceEnvironment);
        if (!environments.isEmpty()) {
            builder.environments(environments.toArray(new String[0]));
        }
        if (!properties.isEmpty()) {
            builder.propertySources(PropertySource.of("pickleflow-scope", properties, Integer.MAX_VALUE));
        }
        for (Consumer<ApplicationContextBuilder> customizer : customizers) {
            customizer.accept(builder);
        }
        ApplicationContext context = builder.start();
        Configuration config = MicronautConfiguration.of(context.getEnvironment());
        context.registerSingleton(Configuration.class, config);
        return context;
    }

    static void releaseLease(ContextLease lease) {
        boolean closeNow;
        synchronized (CACHE_LOCK) {
            lease.activeCount--;
            closeNow = claimClose(lease);
            if (closeNow && lease.cacheKey != null) {
                CONTEXT_CACHE.remove(lease.cacheKey, lease);
            }
        }
        if (closeNow && lease.context.isRunning()) {
            lease.context.close();
        }
    }

    private static void closeIfIdle(ContextLease lease) {
        if (claimClose(lease) && lease.context.isRunning()) {
            lease.context.close();
        }
    }

    /**
     * Makes the calling thread the one that closes {@code lease}'s context, if it is idle, due to close and not
     * already claimed: clearing the cache and releasing the last scope can both find it idle at once.
     *
     * @return whether the caller is to close it
     */
    private static boolean claimClose(ContextLease lease) {
        synchronized (CACHE_LOCK) {
            if (lease.closing || lease.activeCount != 0 || !lease.dirtyOnIdle) {
                return false;
            }
            lease.closing = true;
            return true;
        }
    }

    static boolean looksLikeMicronautBean(Class<?> type) {
        for (Annotation annotation : type.getAnnotations()) {
            Class<? extends Annotation> annType = annotation.annotationType();
            if (annType == Bean.class || annType == Scope.class
                    || annType.isAnnotationPresent(Bean.class)
                    || annType.isAnnotationPresent(Scope.class)) {
                return true;
            }
        }
        // a constructor's @Value is no sign: glue takes one, as a bean does
        for (Field field : type.getDeclaredFields()) {
            if (field.isAnnotationPresent(Value.class) || field.isAnnotationPresent(Inject.class)) {
                return true;
            }
        }
        return false;
    }

    private record ContextKey(List<String> environments, Map<String, String> properties,
                              boolean deduceEnvironment, int customizerIdentity) {}

    static final class ContextLease {
        private final @Nullable ContextKey cacheKey;
        private final ApplicationContext context;
        private int activeCount;
        private boolean dirtyOnIdle;
        private boolean closing;

        private ContextLease(@Nullable ContextKey cacheKey, ApplicationContext context) {
            this.cacheKey = cacheKey;
            this.context = context;
        }
    }

    /** Fluent builder for {@link MicronautContextConfigurer}. */
    public static final class Builder {

        private final List<String> environments = new ArrayList<>();
        private final Map<String, Object> properties = new LinkedHashMap<>();
        private boolean deduceEnvironment;
        private boolean rebuildContext;
        private boolean dirtyAfter;
        private final List<Consumer<ApplicationContextBuilder>> customizers = new ArrayList<>();

        private Builder() {}

        /**
         * Adds Micronaut environment names active for the configured scope.
         *
         * @param envs environment names
         * @return this builder
         */
        public Builder environments(String... envs) {
            Objects.requireNonNull(envs, "envs");
            for (String env : envs) {
                Objects.requireNonNull(env, "env");
                String trimmed = env.trim();
                if (!trimmed.isEmpty()) {
                    environments.add(trimmed);
                }
            }
            return this;
        }

        /**
         * Adds a single property override for the configured scope.
         *
         * @param key   property key
         * @param value property value
         * @return this builder
         */
        public Builder property(String key, Object value) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(value, "value");
            properties.put(key, value);
            return this;
        }

        /**
         * Adds property overrides for the configured scope.
         *
         * @param props property entries
         * @return this builder
         */
        public Builder properties(Map<String, ?> props) {
            Objects.requireNonNull(props, "props");
            for (Map.Entry<String, ?> entry : props.entrySet()) {
                property(entry.getKey(), entry.getValue());
            }
            return this;
        }

        /**
         * Controls whether Micronaut deduces environments ({@code false} by default).
         *
         * @param deduce {@code true} to enable environment deduction
         * @return this builder
         */
        public Builder deduceEnvironment(boolean deduce) {
            this.deduceEnvironment = deduce;
            return this;
        }

        /**
         * Forces a fresh isolated Micronaut context for every invocation of this scope, evicting any cached entry
         * sharing the same key.
         *
         * @param rebuild {@code true} to rebuild the context for each scope
         * @return this builder
         */
        public Builder rebuildContext(boolean rebuild) {
            this.rebuildContext = rebuild;
            return this;
        }

        /**
         * Evicts the cached context so subsequent scopes start fresh after all active readers finish.
         *
         * @param dirty {@code true} to mark dirty after the scope exits
         * @return this builder
         */
        public Builder dirtyAfter(boolean dirty) {
            this.dirtyAfter = dirty;
            return this;
        }

        /**
         * Adds a customizer given the context's builder, after the environments and properties of this builder are set
         * on it and before {@link ApplicationContextBuilder#start()}.
         *
         * @param customizer context builder customizer
         * @return this builder
         */
        public Builder customizer(Consumer<ApplicationContextBuilder> customizer) {
            customizers.add(Objects.requireNonNull(customizer, "customizer"));
            return this;
        }

        /**
         * Builds the immutable {@link MicronautContextConfigurer}.
         *
         * @return configured instance
         */
        public MicronautContextConfigurer build() {
            return new MicronautContextConfigurer(this);
        }
    }

}
