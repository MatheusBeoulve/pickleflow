package io.github.pickleflow.injection.guice.internal;

import com.google.inject.Binding;
import com.google.inject.ConfigurationException;
import com.google.inject.CreationException;
import com.google.inject.Key;
import com.google.inject.Provider;
import com.google.inject.ProvisionException;
import com.google.inject.Scopes;
import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static io.github.pickleflow.injection.guice.internal.GuiceContainer.validateScope;

/** Thread-safe hierarchical {@link Lifetime} backed by Guice and disposing {@link AutoCloseable}s on close. */
final class GuiceLifetime implements Lifetime {

    private static final ThreadLocal<@Nullable GuiceLifetime> ACTIVE_LIFETIME = new ThreadLocal<>();

    private final GuiceContainer.ResolvedInjector resolved;
    private final GuiceContainer container;
    private final @Nullable GuiceLifetime parent;
    private final String scope;
    private final Map<Class<?>, Object> addedInstances = new LinkedHashMap<>();
    private final Map<Key<?>, Object> scopedInstances = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Key<?>, Object> keyLocks = new ConcurrentHashMap<>();
    private final List<AutoCloseable> closeables = new ArrayList<>();
    private final List<AutoCloseable> ownedResources = new ArrayList<>();
    private final Set<GuiceLifetime> children = new LinkedHashSet<>();
    private final Object stateLock = new Object();
    private volatile boolean hasAdded;
    private volatile boolean hasScoped;
    private volatile boolean closed;

    GuiceLifetime(GuiceContainer.ResolvedInjector resolved, GuiceContainer container,
                          @Nullable GuiceLifetime parent, String scope) {
        this.resolved = resolved;
        this.container = container;
        this.parent = parent;
        this.scope = scope;
    }

    @Override
    @SuppressWarnings("try") // enter() binds ACTIVE_LIFETIME for the try-with-resources scope
    public <T> T getInstance(Class<T> type) {
        Objects.requireNonNull(type, "type");
        requireOpen();
        Object added = findAdded(type);
        if (added != null) {
            return type.cast(added);
        }
        Object scoped = findScoped(type);
        if (scoped != null) {
            return type.cast(scoped);
        }
        Object root = findRootInstance(type);
        if (root != null) {
            return type.cast(root);
        }
        CreationException broken = resolved.broken().get(type);
        if (broken != null) {
            throw new IllegalArgumentException("Cannot configure Guice injector for glue class " + type.getName(),
                    broken);
        }
        try (Lifetime.Scope ignored = enter()) {
            return resolved.injector().getInstance(type);
        } catch (ConfigurationException e) {
            throw new NoSuchElementException("No object available for " + type.getName() + ": " + e.getMessage());
        } catch (ProvisionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof NoSuchElementException noSuch) {
                throw noSuch;
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw e;
        }
    }

    @Override
    public <T> Optional<T> findInstance(Class<T> type) {
        Objects.requireNonNull(type, "type");
        requireOpen();
        Object added = findAdded(type);
        if (added != null) {
            return Optional.of(type.cast(added));
        }
        Object scoped = findScoped(type);
        if (scoped != null) {
            return Optional.of(type.cast(scoped));
        }
        Object root = findRootInstance(type);
        if (root != null) {
            return Optional.of(type.cast(root));
        }
        // only a binding to one shared instance: looking up any other would create an object
        Binding<T> binding = resolved.injector().getExistingBinding(Key.get(type));
        if (binding == null || !Scopes.isSingleton(binding)) {
            return Optional.empty();
        }
        return Optional.of(binding.getProvider().get());
    }

    @Override
    public Lifetime.Scope enter() {
        requireOpen();
        GuiceLifetime previous = ACTIVE_LIFETIME.get();
        ACTIVE_LIFETIME.set(this);
        return new Lifetime.Scope() {
            private boolean exited;

            @Override
            public void close() {
                if (exited) {
                    return;
                }
                exited = true;
                if (previous == null) {
                    ACTIVE_LIFETIME.remove();
                } else {
                    ACTIVE_LIFETIME.set(previous);
                }
            }
        };
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (stateLock) {
            requireOpen();
            addedInstances.put(type, instance);
            hasAdded = true;
        }
    }

    @Override
    public void onClose(AutoCloseable resource) {
        Objects.requireNonNull(resource, "resource");
        synchronized (stateLock) {
            requireOpen();
            ownedResources.add(resource);
        }
    }

    @Override
    public Lifetime open(String childScope) {
        String valid = validateScope(childScope);
        synchronized (stateLock) {
            requireOpen();
            GuiceLifetime child = new GuiceLifetime(resolved, container, this, valid);
            children.add(child);
            return child;
        }
    }

    @Override
    public void close() {
        List<GuiceLifetime> openChildren;
        List<AutoCloseable> toClose;
        synchronized (stateLock) {
            if (closed) {
                return;
            }
            closed = true;
            openChildren = new ArrayList<>(children);
            toClose = new ArrayList<>(closeables);
            // the resources handed over close after the objects created for the lifetime, which may use them
            List<AutoCloseable> owned = new ArrayList<>(ownedResources);
            Collections.reverse(owned);
            Collections.reverse(toClose);
            toClose.addAll(owned);
            ownedResources.clear();
            children.clear();
            addedInstances.clear();
            scopedInstances.clear();
            closeables.clear();
            keyLocks.clear();
        }
        if (parent != null) {
            parent.removeChild(this);
        }
        Throwable first = null;
        for (GuiceLifetime child : openChildren) {
            try {
                child.close();
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        for (AutoCloseable closeable : toClose) {
            try {
                closeable.close();
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
        if (first != null) {
            if (first instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed closing lifetime objects", first);
        }
    }

    private void removeChild(GuiceLifetime child) {
        synchronized (stateLock) {
            children.remove(child);
        }
    }

    GuiceLifetime resolveTarget(@Nullable String targetScope) {
        if (targetScope == null) {
            return this;
        }
        for (GuiceLifetime current = this; current != null; current = current.parent) {
            if (current.scope.equals(targetScope)) {
                return current;
            }
        }
        throw new IllegalStateException(
                "Scope '" + targetScope + "' is not active in lifetime '" + scope + "'");
    }

    @SuppressWarnings("unchecked")
    <T> T getOrCreate(Key<T> key, Provider<T> unscoped) {
        requireOpen();
        Object existing = scopedInstances.get(key);
        if (existing != null) {
            return (T) existing;
        }
        Object keyLock = keyLocks.computeIfAbsent(key, ignored -> new Object());
        synchronized (keyLock) {
            requireOpen();
            Object again = scopedInstances.get(key);
            if (again != null) {
                return (T) again;
            }
            T created = unscoped.get();
            @SuppressWarnings("ConstantValue") // Guice Provider.get() may return null at runtime
            boolean skipCache = created == null || Scopes.isCircularProxy(created);
            if (skipCache) {
                return created;
            }
            synchronized (stateLock) {
                if (closed) {
                    IllegalStateException closedEx = new IllegalStateException(
                            "Lifetime for scope '" + scope + "' is already closed");
                    if (created instanceof AutoCloseable closeable) {
                        try {
                            closeable.close();
                        } catch (VirtualMachineError e) {
                            throw e;
                        } catch (Throwable closing) {
                            closedEx.addSuppressed(closing);
                        }
                    }
                    throw closedEx;
                }
                scopedInstances.put(key, created);
                hasScoped = true;
                if (created instanceof AutoCloseable closeable) {
                    closeables.add(closeable);
                }
            }
            return created;
        }
    }

    @Nullable Object findAdded(Class<?> type) {
        for (GuiceLifetime current = this; current != null; current = current.parent) {
            if (!current.hasAdded) {
                continue;
            }
            Object match = findUniqueAssignable(current.addedInstances, type, current.stateLock);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private @Nullable Object findScoped(Class<?> type) {
        Key<?> exactKey = null;
        for (GuiceLifetime current = this; current != null; current = current.parent) {
            if (!current.hasScoped) {
                continue;
            }
            if (exactKey == null) {
                exactKey = Key.get(type);
            }
            Object found;
            synchronized (current.stateLock) {
                found = current.scopedInstances.get(exactKey);
                if (found == null) {
                    found = findUniqueAssignableKey(current.scopedInstances, type);
                }
            }
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private @Nullable Object findRootInstance(Class<?> type) {
        if (!container.hasRootInstances) {
            return null;
        }
        return findUniqueAssignable(container.rootInstances, type, container.lock);
    }

    @SuppressWarnings("SynchronizationOnLocalVariableOrMethodParameter") // guard is caller's shared state lock
    private static @Nullable Object findUniqueAssignable(Map<Class<?>, Object> map, Class<?> wanted,
                                                         Object guard) {
        Object found = null;
        synchronized (guard) {
            Object exact = map.get(wanted);
            if (exact != null) {
                return exact;
            }
            for (Map.Entry<Class<?>, Object> entry : map.entrySet()) {
                if (wanted.isAssignableFrom(entry.getKey())) {
                    if (found != null) {
                        throw new IllegalStateException("Multiple instances match " + wanted.getName());
                    }
                    found = entry.getValue();
                }
            }
        }
        return found;
    }

    private static @Nullable Object findUniqueAssignableKey(Map<Key<?>, Object> map, Class<?> wanted) {
        Object found = null;
        for (Map.Entry<Key<?>, Object> entry : map.entrySet()) {
            Class<?> raw = entry.getKey().getTypeLiteral().getRawType();
            if (wanted.isAssignableFrom(raw)) {
                if (found != null) {
                    throw new IllegalStateException("Multiple scoped objects match " + wanted.getName());
                }
                found = entry.getValue();
            }
        }
        return found;
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("Lifetime for scope '" + scope + "' is already closed");
        }
    }

    @SuppressWarnings("ReferenceEquality") // addSuppressed refuses the exact same throwable instance
    private static Throwable recordFailure(@Nullable Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }

    /** The lifetime running on this thread, which the PickleFlow scopes keep their objects in. */
    static @Nullable GuiceLifetime currentLifetime() {
        return ACTIVE_LIFETIME.get();
    }
}
