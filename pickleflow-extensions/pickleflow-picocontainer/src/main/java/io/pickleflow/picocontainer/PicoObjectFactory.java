package io.pickleflow.picocontainer;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.injection.api.InjectionException;
import io.pickleflow.injection.api.ObjectFactory;
import org.jspecify.annotations.Nullable;
import org.picocontainer.ComponentAdapter;
import org.picocontainer.DefaultPicoContainer;
import org.picocontainer.MutablePicoContainer;
import org.picocontainer.PicoCompositionException;
import org.picocontainer.PicoContainer;
import org.picocontainer.adapters.AbstractAdapter;
import org.picocontainer.behaviors.Caching;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Thread-safe PicoContainer-backed {@link ObjectFactory} supporting per-scope caching and hierarchical
 * {@link #openScope()} isolation.
 */
@ServiceProvider(ObjectFactory.class)
public final class PicoObjectFactory implements ObjectFactory {

    private final MutablePicoContainer container;
    private final @Nullable PicoObjectFactory parent;
    private boolean disposed;

    /**
     * Creates a root PicoContainer-backed object factory.
     */
    public PicoObjectFactory() {
        this.container = new DefaultPicoContainer(new Caching());
        this.parent = null;
    }

    private PicoObjectFactory(PicoObjectFactory parent) {
        this.parent = parent;
        this.container = new DefaultPicoContainer(new Caching(), parent.container);
    }

    @Override
    public <T> Optional<T> get(Class<T> type) throws InjectionException {
        Objects.requireNonNull(type, "type");
        try {
            synchronized (this) {
                if (disposed) {
                    return Optional.empty();
                }
                ComponentAdapter<?> adapter = container.getComponentAdapter(type);
                if (adapter != null) {
                    return Optional.ofNullable(container.getComponent(type));
                }
            }
            return parent != null ? parent.get(type) : Optional.empty();
        } catch (PicoCompositionException e) {
            throw new InjectionException("Failed to resolve " + type.getName(), e);
        }
    }

    @Override
    public <T> Optional<T> get(Class<T> type, String name) throws InjectionException {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(name, "name");
        try {
            synchronized (this) {
                if (disposed) {
                    return Optional.empty();
                }
                Object value = container.getComponent(name);
                if (value != null && type.isInstance(value)) {
                    return Optional.of(type.cast(value));
                }
            }
            return parent != null ? parent.get(type, name) : Optional.empty();
        } catch (PicoCompositionException e) {
            throw new InjectionException("Failed to resolve " + type.getName() + " named '" + name + "'", e);
        }
    }

    @Override
    public synchronized void register(Class<?> type) throws InjectionException {
        Objects.requireNonNull(type, "type");
        if (disposed || container.getComponentAdapter(type) != null) {
            return;
        }
        if (!Modifier.isPublic(type.getModifiers()) || !hasPublicConstructor(type)) {
            throw new InjectionException(
                    "PicoObjectFactory requires a public class with a public constructor: " + type.getName());
        }
        try {
            container.addComponent(type, type);
        } catch (PicoCompositionException e) {
            throw new InjectionException("Failed to register " + type.getName(), e);
        }
    }

    @Override
    public synchronized <T> void registerFactory(Class<T> type, Function<? super ObjectFactory, ? extends T> factory)
            throws InjectionException {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(factory, "factory");
        if (disposed || container.getComponentAdapter(type) != null) {
            return;
        }
        try {
            container.addAdapter(new FactoryAdapter<>(type, factory, this));
        } catch (PicoCompositionException e) {
            throw new InjectionException("Failed to register factory for " + type.getName(), e);
        }
    }

    @Override
    public synchronized <T> void register(Class<T> type, T instance) throws InjectionException {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        if (disposed) {
            return;
        }
        try {
            if (container.getComponentAdapter(type) != null) {
                container.removeComponent(type);
            }
            container.addComponent(type, instance);
        } catch (PicoCompositionException e) {
            throw new InjectionException("Failed to register instance for " + type.getName(), e);
        }
    }

    @Override
    public synchronized <T> void register(Class<T> type, String name, T instance) throws InjectionException {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(instance, "instance");
        if (disposed) {
            return;
        }
        try {
            if (container.getComponentAdapter(name) != null) {
                container.removeComponent(name);
            }
            container.addComponent(name, instance);
        } catch (PicoCompositionException e) {
            throw new InjectionException("Failed to register named instance '" + name + "' for " + type.getName(), e);
        }
    }

    @Override
    public ObjectFactory openScope() {
        return new PicoObjectFactory(this);
    }

    @Override
    public synchronized void close() throws InjectionException {
        if (disposed) {
            return;
        }
        disposed = true;
        try {
            container.dispose();
        } catch (RuntimeException e) {
            throw new InjectionException("Failed to dispose PicoContainer scope", e);
        }
    }

    /** Creates its type with a factory, from the scope it was registered in; Pico caches the instance per scope. */
    private static final class FactoryAdapter<T> extends AbstractAdapter<T> {

        private final Function<? super ObjectFactory, ? extends T> factory;
        private final ObjectFactory scope;
        private boolean creating;

        FactoryAdapter(Class<T> type, Function<? super ObjectFactory, ? extends T> factory, ObjectFactory scope) {
            super(type, type);
            this.factory = factory;
            this.scope = scope;
        }

        @Override
        public synchronized T getComponentInstance(PicoContainer container, Type into) {
            Class<? extends T> type = getComponentImplementation();
            if (creating) {
                throw new InjectionException("Circular dependency while creating " + type.getName());
            }
            creating = true;
            try {
                T instance = factory.apply(scope);
                if (instance == null) {
                    throw new InjectionException("Factory returned null for " + type.getName());
                }
                return instance;
            } finally {
                creating = false;
            }
        }

        @Override
        public void verify(PicoContainer container) {}

        @Override
        public String getDescriptor() {
            return "Factory";
        }
    }

    private static boolean hasPublicConstructor(Class<?> type) {
        for (Constructor<?> ctor : type.getConstructors()) {
            if (Modifier.isPublic(ctor.getModifiers())) {
                return true;
            }
        }
        return false;
    }
}
