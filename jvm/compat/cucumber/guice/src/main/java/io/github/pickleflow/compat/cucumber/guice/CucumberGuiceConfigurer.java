package io.github.pickleflow.compat.cucumber.guice;

import com.google.inject.ConfigurationException;
import com.google.inject.Injector;
import com.google.inject.Key;
import io.cucumber.guice.InjectorSource;
import io.cucumber.guice.ScenarioScope;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.ContextConfigurer;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Runs each scope it configures on the injector a cucumber-guice {@link InjectorSource} gives, as cucumber-guice runs
 * each scenario: the scope's glue comes from that injector, inside its {@link ScenarioScope}, entered when the scope
 * starts and exited when it ends. What PickleFlow gives the scope, and what its enclosing scopes hold, comes first.
 *
 * <p>An injector serves one scope at a time, as under cucumber-guice one serves one thread's scenarios one after
 * another: scopes running together each have their own, and a scope that ends gives its injector to the next. Its
 * singletons are so shared by the scenarios it serves, as they are by those of a cucumber-guice thread. A run's
 * injectors are dropped when it ends: the next run gets new ones, as each cucumber run does.</p>
 */
public final class CucumberGuiceConfigurer implements ContextConfigurer {

    /** The injectors of each source not serving a scope, the one used last first. */
    private static final Map<Class<?>, Deque<Injector>> IDLE = new ConcurrentHashMap<>();
    /** Drops the idle injectors when a run ends, as cucumber-guice makes its injectors anew for each run. */
    private static final AutoCloseable RELEASE_AT_RUN_END = IDLE::clear;

    private final Class<? extends InjectorSource> source;

    /**
     * @param source the class implementing {@link InjectorSource}, with a public constructor taking nothing
     * @throws IllegalArgumentException if {@code source} does not implement it
     */
    public CucumberGuiceConfigurer(Class<?> source) {
        Objects.requireNonNull(source, "source");
        if (!InjectorSource.class.isAssignableFrom(source)) {
            throw new IllegalArgumentException(source.getName() + " does not implement " + InjectorSource.class.getName());
        }
        this.source = source.asSubclass(InjectorSource.class);
    }

    @Override
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        // the injectors kept for later scopes of the run close when it ends; handed once per run however often
        scope.onRunEnd(RELEASE_AT_RUN_END);
        Injector injector = lease();
        ScenarioScope scenarioScope;
        try {
            scenarioScope = injector.getInstance(ScenarioScope.class);
        } catch (ConfigurationException e) {
            giveBack(injector);
            throw new IllegalStateException("The injector " + source.getName() + " gives has no "
                    + ScenarioScope.class.getName() + ": create it with CucumberModules.createScenarioModule(), as "
                    + "cucumber-guice asks", e);
        }
        scenarioScope.enterScope();
        Lifetime original = scope.lifetime();
        InjectorLifetime lifetime = new InjectorLifetime(original, injector, () -> {
            try {
                scenarioScope.exitScope();
            } finally {
                giveBack(injector);
            }
        });
        try {
            scope.runIn(lifetime);
        } catch (RuntimeException | Error e) {
            lifetime.close();
            throw e;
        }
    }

    private Injector lease() {
        Injector idle = IDLE.computeIfAbsent(source, ignored -> new ConcurrentLinkedDeque<>()).pollFirst();
        return idle != null ? idle : create();
    }

    private void giveBack(Injector injector) {
        IDLE.computeIfAbsent(source, ignored -> new ConcurrentLinkedDeque<>()).addFirst(injector);
    }

    private Injector create() {
        InjectorSource instance;
        try {
            instance = source.getConstructor().newInstance();
        } catch (InvocationTargetException e) {
            throw instantiationFailed(e.getCause() != null ? e.getCause() : e);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw instantiationFailed(e);
        }
        Injector injector = instance.getInjector();
        if (injector == null) {
            throw new IllegalStateException(source.getName() + ".getInjector() gave no injector");
        }
        return injector;
    }

    private IllegalStateException instantiationFailed(Throwable cause) {
        return new IllegalStateException("Instantiation of '" + source.getName() + "' failed. Check the caused by "
                + "exception and ensure your InjectorSource implementation is accessible and has a public zero args "
                + "constructor.", cause);
    }

    /**
     * A scope's lifetime whose glue comes from an injector: what the scope was given, or its enclosing scopes hold,
     * comes first, then the injector.
     */
    private static final class InjectorLifetime implements Lifetime {

        private final Lifetime original;
        private final Injector injector;
        private final @Nullable Runnable onEnd;
        private final Map<Class<?>, Object> added = new LinkedHashMap<>();
        private final List<AutoCloseable> closeables = new ArrayList<>();
        private volatile boolean hasAdded;
        private volatile boolean closed;

        private InjectorLifetime(Lifetime original, Injector injector, @Nullable Runnable onEnd) {
            this.original = original;
            this.injector = injector;
            this.onEnd = onEnd;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Optional<T> given = given(type);
            if (given.isPresent()) {
                return given.get();
            }
            try {
                return injector.getInstance(type);
            } catch (ConfigurationException e) {
                throw new NoSuchElementException(
                        "No object available for " + type.getName() + ": " + e.getMessage(), e);
            }
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Optional<T> given = given(type);
            if (given.isPresent()) {
                return given;
            }
            return injector.getExistingBinding(Key.get(type)) == null
                    ? Optional.empty()
                    : Optional.of(injector.getInstance(type));
        }

        private <T> Optional<T> given(Class<T> type) {
            requireOpen();
            if (hasAdded) {
                Object own = findAssignable(type);
                if (own != null) {
                    return Optional.of(type.cast(own));
                }
            }
            return original.findInstance(type);
        }

        private @Nullable Object findAssignable(Class<?> type) {
            synchronized (this) {
                Object exact = added.get(type);
                if (exact != null) {
                    return exact;
                }
                Object found = null;
                for (Map.Entry<Class<?>, Object> entry : added.entrySet()) {
                    if (type.isAssignableFrom(entry.getKey())) {
                        if (found != null) {
                            throw new IllegalStateException("Multiple instances match " + type.getName());
                        }
                        found = entry.getValue();
                    }
                }
                return found;
            }
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(instance, "instance");
            synchronized (this) {
                requireOpen();
                added.put(type, instance);
                hasAdded = true;
            }
        }

        @Override
        public void onClose(AutoCloseable resource) {
            Objects.requireNonNull(resource, "resource");
            synchronized (this) {
                requireOpen();
                closeables.add(resource);
            }
        }

        @Override
        public Lifetime open(String scope) {
            Lifetime child = original.open(scope);
            InjectorLifetime wrapped = new InjectorLifetime(child, injector, null);
            child.onClose(wrapped);
            return wrapped;
        }

        @Override
        public Scope enter() {
            return original.enter();
        }

        @Override
        public void close() {
            List<AutoCloseable> closing;
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
                closing = new ArrayList<>(closeables);
                closeables.clear();
                added.clear();
            }
            Throwable first = null;
            for (int i = closing.size() - 1; i >= 0; i--) {
                try {
                    closing.get(i).close();
                } catch (Exception | Error e) {
                    first = record(first, e);
                }
            }
            if (onEnd != null) {
                try {
                    onEnd.run();
                } catch (RuntimeException | Error e) {
                    first = record(first, e);
                }
            }
            if (first instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (first instanceof Error error) {
                throw error;
            }
            if (first != null) {
                throw new IllegalStateException("Closing a scenario's injector lifetime failed", first);
            }
        }

        private static Throwable record(@Nullable Throwable first, Throwable next) {
            if (first == null) {
                return next;
            }
            first.addSuppressed(next);
            return first;
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime is closed");
            }
        }
    }
}
