package io.pickleflow.platform;

import io.pickleflow.injection.api.InjectionException;
import io.pickleflow.injection.api.ObjectFactory;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Discovers the active {@link ObjectFactory} implementation via {@link ServiceLoader} or provides a thread-safe
 * fallback factory supporting zero-reflection glue factories, explicit instance registration, and lazy no-arg
 * instantiation per scope.
 */
public final class ObjectFactories {

    private ObjectFactories() {}

    interface FactoryCapable {
        void registerFactory(Class<?> type, Function<ObjectFactory, ?> factory);
    }

    /**
     * Creates a fresh root {@link ObjectFactory} from {@link ServiceLoader} (for example {@code PicoObjectFactory}),
     * falling back to an in-memory scoped map factory when no provider is registered.
     *
     * @param classLoader class loader searched for {@link ObjectFactory} providers
     * @return fresh root object factory
     */
    public static ObjectFactory createRoot(ClassLoader classLoader) {
        Objects.requireNonNull(classLoader, "classLoader");
        return ServiceLoader.load(ObjectFactory.class, classLoader)
                .stream()
                .findFirst()
                .map(ServiceLoader.Provider::get)
                .orElseGet(() -> new MapObjectFactory(null));
    }

    private static final class MapObjectFactory implements ObjectFactory, FactoryCapable {

        private final @Nullable MapObjectFactory parent;
        private final Map<Class<?>, Object> byType = new ConcurrentHashMap<>();
        private final Map<String, Object> byName = new ConcurrentHashMap<>();
        private final Map<Class<?>, Function<ObjectFactory, ?>> factories = new ConcurrentHashMap<>();
        private final Set<Class<?>> registeredTypes = ConcurrentHashMap.newKeySet();
        private final ThreadLocal<Set<Class<?>>> instantiating = ThreadLocal.withInitial(LinkedHashSet::new);

        private MapObjectFactory(@Nullable MapObjectFactory parent) {
            this.parent = parent;
        }

        @Override
        public <T> Optional<T> get(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object found = byType.get(type);
            if (found != null) {
                return Optional.of(type.cast(found));
            }
            Function<ObjectFactory, ?> factory = factories.get(type);
            if (factory != null) {
                return Optional.of(instantiateWithFactory(type, factory));
            }
            if (registeredTypes.contains(type)) {
                return Optional.ofNullable(instantiateIfRegistered(type));
            }
            return parent != null ? parent.get(type) : Optional.empty();
        }

        private <T> T instantiateWithFactory(Class<T> type, Function<ObjectFactory, ?> factory) {
            Set<Class<?>> active = instantiating.get();
            if (!active.add(type)) {
                throw new InjectionException("Circular dependency while instantiating " + type.getName());
            }
            try {
                synchronized (this) {
                    Object existing = byType.get(type);
                    if (existing != null) {
                        return type.cast(existing);
                    }
                    Object created = factory.apply(this);
                    if (created == null) {
                        throw new InjectionException("Factory returned null for " + type.getName());
                    }
                    T instance = type.cast(created);
                    byType.put(type, instance);
                    return instance;
                }
            } finally {
                active.remove(type);
                if (active.isEmpty()) {
                    instantiating.remove();
                }
            }
        }

        private <T> @Nullable T instantiateIfRegistered(Class<T> type) {
            synchronized (this) {
                Object existing = byType.get(type);
                if (existing != null) {
                    return type.cast(existing);
                }
                if (!registeredTypes.contains(type)) {
                    return null;
                }
                try {
                    Constructor<T> ctor = type.getDeclaredConstructor();
                    ctor.trySetAccessible();
                    T instance = ctor.newInstance();
                    byType.put(type, instance);
                    return instance;
                } catch (NoSuchMethodException e) {
                    return null;
                } catch (ReflectiveOperationException e) {
                    throw new InjectionException("Failed to instantiate " + type.getName(), e);
                }
            }
        }

        @Override
        public <T> Optional<T> get(Class<T> type, String name) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(name, "name");
            Object found = byName.get(name);
            if (found != null && type.isInstance(found)) {
                return Optional.of(type.cast(found));
            }
            return parent != null ? parent.get(type, name) : Optional.empty();
        }

        @Override
        public void register(Class<?> type) {
            Objects.requireNonNull(type, "type");
            if (!hasBinding(type)) {
                registeredTypes.add(type);
            }
        }

        @Override
        public void registerFactory(Class<?> type, Function<ObjectFactory, ?> factory) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(factory, "factory");
            if (!hasBinding(type)) {
                factories.put(type, factory);
            }
        }

        private boolean hasBinding(Class<?> type) {
            return byType.containsKey(type)
                    || factories.containsKey(type)
                    || registeredTypes.contains(type)
                    || (parent != null && parent.hasBinding(type));
        }

        @Override
        public <T> void register(Class<T> type, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(instance, "instance");
            byType.put(type, type.cast(instance));
        }

        @Override
        public <T> void register(Class<T> type, String name, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(instance, "instance");
            byName.put(name, instance);
        }

        @Override
        public ObjectFactory openScope() {
            return new MapObjectFactory(this);
        }

        @Override
        public void close() {
            byType.clear();
            byName.clear();
            factories.clear();
            registeredTypes.clear();
            instantiating.remove();
        }
    }
}
