package io.github.pickleflow.starter.cdi;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.cdi.CdiObjectContainer;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import jakarta.enterprise.inject.se.SeContainerInitializer;
import jakarta.enterprise.inject.spi.BeanManager;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs each scope it configures in a CDI SE container of its own, made as the {@link CdiScenarios} class it is made
 * with describes, through {@link CdiObjectContainer}: the container starts on the scope's first lookup and stops
 * when the scope ends.
 *
 * <p>A scope's lifetime looks up what the scope was given first, then the container's beans, then what the run
 * gives, and makes the rest unmanaged, as {@link CdiObjectContainer} does.</p>
 */
public final class CdiScenariosConfigurer implements ContextConfigurer {

    private final Class<?> scenariosClass;
    private final CdiScenarios described;

    /**
     * Creates a configurer giving scopes the container {@code scenariosClass} describes: the constructor
     * {@link CdiScenarios} binds a class with.
     *
     * @param scenariosClass a class annotated with {@link CdiScenarios}
     * @throws IllegalArgumentException when {@code scenariosClass} is not annotated with it
     */
    public CdiScenariosConfigurer(Class<?> scenariosClass) {
        this.scenariosClass = Objects.requireNonNull(scenariosClass, "scenariosClass");
        CdiScenarios annotation = scenariosClass.getAnnotation(CdiScenarios.class);
        if (annotation == null) {
            throw new IllegalArgumentException("CDI scenarios need a class annotated with @CdiScenarios: "
                    + scenariosClass.getName());
        }
        this.described = annotation;
    }

    @Override
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        Lifetime original = scope.lifetime();
        CdiObjectContainer container = new CdiObjectContainer(this::initializer);
        original.findInstance(Configuration.class)
                .ifPresent(configuration -> container.addInstance(Configuration.class, configuration));
        Lifetime cdi = container.open(ScopedLifetimeSupport.resolveScopeName(scope.node().descriptor().scope()));
        ScenarioLifetime lifetime = new ScenarioLifetime(cdi, original, null);
        try {
            scope.runIn(lifetime);
        } catch (RuntimeException | Error e) {
            try {
                lifetime.close();
            } catch (RuntimeException | Error closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    /** An initializer making the container {@link CdiScenarios} describes. */
    private SeContainerInitializer initializer() {
        SeContainerInitializer initializer = SeContainerInitializer.newInstance();
        if (!described.discovery()) {
            initializer.disableDiscovery();
        }
        if (described.beanClasses().length > 0) {
            initializer.addBeanClasses(described.beanClasses());
        }
        if (described.packages().length > 0) {
            initializer.addPackages(true, described.packages());
        }
        if (described.extensions().length > 0) {
            initializer.addExtensions(described.extensions());
        }
        if (described.alternatives().length > 0) {
            initializer.selectAlternatives(described.alternatives());
        }
        return initializer;
    }

    @Override
    public String toString() {
        return "CdiScenariosConfigurer[" + scenariosClass.getName() + "]";
    }

    /** A scope's lifetime on a lifetime of its own CDI container, the run's objects after the container's beans. */
    private static final class ScenarioLifetime implements Lifetime {

        private final Lifetime cdi;
        private final Lifetime original;
        private final @Nullable ScenarioLifetime enclosing;
        private final Map<Class<?>, Object> added = new LinkedHashMap<>();
        private final List<ScenarioLifetime> children = new ArrayList<>();
        private final Object stateLock = new Object();
        private boolean closed;

        private ScenarioLifetime(Lifetime cdi, Lifetime original, @Nullable ScenarioLifetime enclosing) {
            this.cdi = cdi;
            this.original = original;
            this.enclosing = enclosing;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object own = findOwn(type);
            if (own != null) {
                return type.cast(own);
            }
            if (isBean(type)) {
                return cdi.getInstance(type);
            }
            Optional<T> given = original.findInstance(type);
            return given.isPresent() ? given.get() : cdi.getInstance(type);
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object own = findOwn(type);
            if (own != null) {
                return Optional.of(type.cast(own));
            }
            Optional<T> fromCdi = cdi.findInstance(type);
            return fromCdi.isPresent() ? fromCdi : original.findInstance(type);
        }

        /** Whether the scope's container has a bean of {@code type}, starting it when it has not started. */
        private boolean isBean(Class<?> type) {
            return !cdi.getInstance(BeanManager.class).getBeans(type).isEmpty();
        }

        private @Nullable Object findOwn(Class<?> type) {
            for (ScenarioLifetime current = this; current != null; current = current.enclosing) {
                synchronized (current.stateLock) {
                    current.requireOpen();
                    Object own = current.added.get(type);
                    if (own != null) {
                        return own;
                    }
                }
            }
            return null;
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(instance, "instance");
            synchronized (stateLock) {
                requireOpen();
                added.put(type, instance);
            }
        }

        @Override
        public void onClose(AutoCloseable resource) {
            Objects.requireNonNull(resource, "resource");
            synchronized (stateLock) {
                requireOpen();
            }
            cdi.onClose(resource);
        }

        @Override
        public Lifetime open(String scope) {
            synchronized (stateLock) {
                requireOpen();
                ScenarioLifetime child = new ScenarioLifetime(cdi.open(scope), original, this);
                children.add(child);
                return child;
            }
        }

        @Override
        public Lifetime.Scope enter() {
            Lifetime.Scope cdiScope = cdi.enter();
            Lifetime.Scope originalScope = original.enter();
            return () -> {
                try {
                    originalScope.close();
                } finally {
                    cdiScope.close();
                }
            };
        }

        @Override
        public void close() {
            List<ScenarioLifetime> openChildren;
            synchronized (stateLock) {
                if (closed) {
                    return;
                }
                closed = true;
                openChildren = new ArrayList<>(children);
                children.clear();
                added.clear();
            }
            if (enclosing != null) {
                synchronized (enclosing.stateLock) {
                    enclosing.children.remove(this);
                }
            }
            Throwable first = null;
            for (ScenarioLifetime child : openChildren) {
                try {
                    child.close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            try {
                cdi.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
            ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing a CDI scenario lifetime");
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime is closed");
            }
        }
    }
}
