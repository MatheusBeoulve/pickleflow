package com.acme.shop.support;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Minimal scoped DI container demonstrating how applications wire PickleFlow glue classes and scoped beans with
 * constructor injection and {@link AutoCloseable} teardown.
 */
public final class SimpleObjectContainer implements ObjectContainer {

    private final Set<Class<?>> glueClasses = ConcurrentHashMap.newKeySet();
    private final Map<String, Map<Class<?>, Supplier<?>>> scopedFactories = new LinkedHashMap<>();

    public <T> SimpleObjectContainer register(String scope, Class<T> type, Supplier<? extends T> factory) {
        scopedFactories.computeIfAbsent(scope, ignored -> new LinkedHashMap<>()).put(type, factory);
        return this;
    }

    @Override
    public void addClass(Class<?> glueClass) {
        glueClasses.add(glueClass);
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        register("run", type, () -> instance);
    }

    @Override
    public Lifetime open(String scope) {
        return new ScopedLifetime(scope, null);
    }

    private final class ScopedLifetime implements Lifetime {

        private final String scope;
        private final @Nullable ScopedLifetime parent;
        private final Map<Class<?>, Object> instances = Collections.synchronizedMap(new LinkedHashMap<>());
        private final List<AutoCloseable> owned = Collections.synchronizedList(new ArrayList<>());

        private ScopedLifetime(String scope, @Nullable ScopedLifetime parent) {
            this.scope = scope;
            this.parent = parent;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            Object existing = instances.get(type);
            if (existing != null) {
                return type.cast(existing);
            }
            Supplier<?> factory = scopedFactories.getOrDefault(scope, Map.of()).get(type);
            if (factory != null) {
                Object created = factory.get();
                instances.putIfAbsent(type, created);
                return type.cast(instances.get(type));
            }
            if (parent != null && !glueClasses.contains(type)) {
                return parent.getInstance(type);
            }
            if (!glueClasses.contains(type)) {
                throw new NoSuchElementException("No bean or glue registered for " + type.getName());
            }
            synchronized (instances) {
                Object again = instances.get(type);
                if (again != null) {
                    return type.cast(again);
                }
                T created = instantiate(type);
                instances.put(type, created);
                return created;
            }
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {
            owned.add(resource);
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String childScope) {
            return new ScopedLifetime(childScope, this);
        }

        @Override
        public void close() {
            List<Object> created;
            synchronized (instances) {
                created = new ArrayList<>(instances.values());
            }
            Collections.reverse(created);
            synchronized (owned) {
                List<Object> handedOver = new ArrayList<>(owned);
                owned.clear();
                Collections.reverse(handedOver);
                created.addAll(handedOver);
            }
            Throwable first = null;
            for (Object instance : created) {
                if (instance instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Throwable e) {
                        if (first == null) {
                            first = e;
                        } else if (first != e) {
                            first.addSuppressed(e);
                        }
                    }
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
                throw new IllegalStateException("Failed closing lifetime object", first);
            }
        }

        @SuppressWarnings("unchecked")
        private <T> T instantiate(Class<T> type) {
            Constructor<?>[] constructors = type.getDeclaredConstructors();
            Constructor<?> target = constructors[0];
            for (Constructor<?> candidate : constructors) {
                if (candidate.getParameterCount() > target.getParameterCount()) {
                    target = candidate;
                }
            }
            target.setAccessible(true);
            Class<?>[] paramTypes = target.getParameterTypes();
            Object[] args = new Object[paramTypes.length];
            for (int i = 0; i < paramTypes.length; i++) {
                args[i] = getInstance(paramTypes[i]);
            }
            try {
                return (T) target.newInstance(args);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot construct glue " + type.getName(), e);
            }
        }
    }
}
