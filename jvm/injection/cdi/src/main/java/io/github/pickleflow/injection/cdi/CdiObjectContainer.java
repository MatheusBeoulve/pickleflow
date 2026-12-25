package io.github.pickleflow.injection.cdi;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Default;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.literal.NamedLiteral;
import jakarta.enterprise.inject.se.SeContainer;
import jakarta.enterprise.inject.se.SeContainerInitializer;
import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.inject.spi.AnnotatedType;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.enterprise.inject.spi.InjectionTarget;
import jakarta.enterprise.inject.spi.Unmanaged;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * {@link ObjectContainer} backed by Jakarta CDI SE, running glue as cucumber-jakarta-cdi does: a {@link Lifetime}
 * that looks up an object it was not given starts a CDI container of its own, and closes it when it closes. A
 * scenario so has a container of its own, and what is {@code @ApplicationScoped} lives for the scenario.
 *
 * <p>In each container, glue classes that are no beans of it are added as beans, read from their own annotations,
 * and so are the types of objects the container and the lifetime were given, made to give those objects. Looking up
 * a type that is no bean makes it unmanaged, injected and once for the lifetime, as cucumber-jakarta-cdi does. A
 * lifetime looks up first what it, its enclosing lifetimes and the container were given, by any type a given object
 * is assignable to.</p>
 *
 * <p>Several containers run at once when scenarios do: an implementation that names its containers, as Weld does
 * with {@code containerId}, gets a name of its own for each.</p>
 */
public final class CdiObjectContainer implements ObjectContainer {

    private static final AtomicLong CONTAINER_IDS = new AtomicLong();

    private final Supplier<SeContainerInitializer> initializers;
    private final Set<Class<?>> glueClasses = new LinkedHashSet<>();
    private final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    private final Object lock = new Object();
    private boolean opened;

    /** Creates a container starting CDI through {@link SeContainerInitializer#newInstance()}. */
    public CdiObjectContainer() {
        this(SeContainerInitializer::newInstance);
    }

    /**
     * @param initializers gives a new initializer for each CDI container a lifetime starts
     */
    public CdiObjectContainer(Supplier<SeContainerInitializer> initializers) {
        this.initializers = Objects.requireNonNull(initializers, "initializers");
    }

    @Override
    public void addClass(Class<?> glueClass) {
        Objects.requireNonNull(glueClass, "glueClass");
        synchronized (lock) {
            requireNotOpened();
            glueClasses.add(glueClass);
        }
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (lock) {
            requireNotOpened();
            rootInstances.put(type, instance);
        }
    }

    @Override
    public Lifetime open(String scope) {
        Objects.requireNonNull(scope, "scope");
        Setup setup;
        synchronized (lock) {
            opened = true;
            setup = new Setup(initializers, Set.copyOf(glueClasses), Map.copyOf(rootInstances));
        }
        return new CdiLifetime(setup, null, scope);
    }

    private void requireNotOpened() {
        if (opened) {
            throw new IllegalStateException("Cannot modify container after a lifetime has been opened");
        }
    }

    /** What every lifetime of one container shares. */
    private record Setup(Supplier<SeContainerInitializer> initializers, Set<Class<?>> glueClasses,
                         Map<Class<?>, Object> rootInstances) {}

    /** A lifetime starting a CDI container of its own on its first lookup of an object it was not given. */
    private static final class CdiLifetime implements Lifetime {

        private final Setup setup;
        private final @Nullable CdiLifetime parent;
        private final String scope;
        private final Map<Class<?>, Object> added = new LinkedHashMap<>();
        private final List<AutoCloseable> closeables = new ArrayList<>();
        private final Map<Class<?>, Unmanaged.UnmanagedInstance<?>> unmanaged = new LinkedHashMap<>();
        private final Set<CdiLifetime> children = new LinkedHashSet<>();
        private final Object lock = new Object();
        private @Nullable SeContainer container;
        private boolean closed;

        private CdiLifetime(Setup setup, @Nullable CdiLifetime parent, String scope) {
            this.setup = setup;
            this.parent = parent;
            this.scope = scope;
        }

        @Override
        @SuppressWarnings("resource") // the lifetime's own container, closed when the lifetime closes
        public <T> T getInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object given = findGiven(type);
            if (given != null) {
                return type.cast(given);
            }
            SeContainer running = container();
            Instance<T> selected = running.select(type);
            if (selected.isUnsatisfied()) {
                return makeUnmanaged(type, running);
            }
            requireUnambiguous(selected, type);
            return selected.get();
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object given = findGiven(type);
            if (given != null) {
                return Optional.of(type.cast(given));
            }
            SeContainer running;
            synchronized (lock) {
                requireOpen();
                running = container;
            }
            // only from a container already running: finding starts none
            if (running == null) {
                return Optional.empty();
            }
            Instance<T> selected = running.select(type);
            requireUnambiguous(selected, type);
            return selected.isResolvable() ? Optional.of(selected.get()) : Optional.empty();
        }

        @Override
        public Optional<Object> findInstance(String name) {
            Objects.requireNonNull(name, "name");
            SeContainer running;
            synchronized (lock) {
                requireOpen();
                running = container;
            }
            // only from a container already running: finding starts none
            if (running == null) {
                return Optional.empty();
            }
            Instance<Object> selected = running.select(Object.class, NamedLiteral.of(name));
            if (selected.isAmbiguous()) {
                throw new IllegalStateException("Multiple beans are named '" + name + "'");
            }
            return selected.isResolvable() ? Optional.of(selected.get()) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(instance, "instance");
            synchronized (lock) {
                requireOpen();
                added.put(type, instance);
            }
        }

        @Override
        public void onClose(AutoCloseable resource) {
            Objects.requireNonNull(resource, "resource");
            synchronized (lock) {
                requireOpen();
                closeables.add(resource);
            }
        }

        @Override
        public Scope enter() {
            synchronized (lock) {
                requireOpen();
            }
            // nothing to bind: a lifetime's beans live in its own container, not in a thread's
            return () -> { };
        }

        @Override
        public Lifetime open(String childScope) {
            Objects.requireNonNull(childScope, "childScope");
            CdiLifetime child = new CdiLifetime(setup, this, childScope);
            synchronized (lock) {
                requireOpen();
                children.add(child);
            }
            return child;
        }

        @Override
        public void close() {
            List<CdiLifetime> closingChildren;
            List<AutoCloseable> closing;
            List<Unmanaged.UnmanagedInstance<?>> disposing;
            SeContainer stopping;
            synchronized (lock) {
                if (closed) {
                    return;
                }
                closed = true;
                closingChildren = new ArrayList<>(children);
                closing = new ArrayList<>(closeables);
                disposing = new ArrayList<>(unmanaged.values());
                stopping = container;
                children.clear();
                closeables.clear();
                unmanaged.clear();
                container = null;
            }
            Throwable first = null;
            for (int i = closingChildren.size() - 1; i >= 0; i--) {
                try {
                    closingChildren.get(i).close();
                } catch (RuntimeException | Error e) {
                    first = record(first, e);
                }
            }
            for (int i = disposing.size() - 1; i >= 0; i--) {
                try {
                    disposing.get(i).preDestroy().dispose();
                } catch (RuntimeException | Error e) {
                    first = record(first, e);
                }
            }
            if (stopping != null) {
                try {
                    stopping.close();
                } catch (RuntimeException | Error e) {
                    first = record(first, e);
                }
            }
            // the resources handed over last: the objects disposed of above may use them while disposed of
            for (int i = closing.size() - 1; i >= 0; i--) {
                try {
                    closing.get(i).close();
                } catch (Exception | Error e) {
                    first = record(first, e);
                }
            }
            if (parent != null) {
                parent.detach(this);
            }
            if (first instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (first instanceof Error error) {
                throw error;
            }
            if (first != null) {
                throw new IllegalStateException("Closing the '" + scope + "' lifetime failed", first);
            }
        }

        private void detach(CdiLifetime child) {
            synchronized (lock) {
                children.remove(child);
            }
        }

        /** What this lifetime, an enclosing one or the container was given, nearest first. */
        private @Nullable Object findGiven(Class<?> type) {
            synchronized (lock) {
                requireOpen();
            }
            return findGivenOpenOrNot(type);
        }

        /**
         * As {@link #findGiven}, for a bean giving it, whose lifetime may be closing: in each lifetime from this one
         * out, then in the container, an object given as {@code type}, else the one object given as a type assignable
         * to it.
         *
         * @throws IllegalStateException if, where the first is found, several are given as types assignable to it
         */
        private @Nullable Object findGivenOpenOrNot(Class<?> type) {
            Object own;
            synchronized (lock) {
                own = findAssignable(added, type);
            }
            if (own != null) {
                return own;
            }
            if (parent != null) {
                return parent.findGivenOpenOrNot(type);
            }
            return findAssignable(setup.rootInstances(), type);
        }

        private static @Nullable Object findAssignable(Map<Class<?>, Object> given, Class<?> type) {
            Object exact = given.get(type);
            if (exact != null) {
                return exact;
            }
            Object found = null;
            for (Map.Entry<Class<?>, Object> entry : given.entrySet()) {
                if (type.isAssignableFrom(entry.getKey())) {
                    if (found != null) {
                        throw new IllegalStateException("Several given objects are " + type.getName());
                    }
                    found = entry.getValue();
                }
            }
            return found;
        }

        private static void requireUnambiguous(Instance<?> selected, Class<?> type) {
            if (selected.isAmbiguous()) {
                throw new IllegalStateException("Several beans of the CDI container are " + type.getName());
            }
        }

        /** The types of every object given to this lifetime, its enclosing ones and the container. */
        private Set<Class<?>> givenTypes() {
            Set<Class<?>> types = new LinkedHashSet<>(setup.rootInstances().keySet());
            for (CdiLifetime at = this; at != null; at = at.parent) {
                synchronized (at.lock) {
                    types.addAll(at.added.keySet());
                }
            }
            return types;
        }

        @SuppressWarnings("resource") // started for this lifetime, kept to close when the lifetime closes
        private SeContainer container() {
            synchronized (lock) {
                requireOpen();
                SeContainer running = container;
                if (running == null) {
                    running = start();
                    container = running;
                }
                return running;
            }
        }

        private SeContainer start() {
            SeContainerInitializer initializer = setup.initializers().get();
            initializer.addExtensions(new LifetimeExtension(setup.glueClasses(), givenTypes(), this));
            nameContainer(initializer, "pickleflow-" + scope + "-" + CONTAINER_IDS.incrementAndGet());
            return initializer.initialize();
        }

        private <T> T makeUnmanaged(Class<T> type, SeContainer running) {
            synchronized (lock) {
                requireOpen();
                Unmanaged.UnmanagedInstance<?> existing = unmanaged.get(type);
                if (existing != null) {
                    return type.cast(existing.get());
                }
                if (type.isInterface() || Modifier.isAbstract(type.getModifiers()) || type.isPrimitive()
                        || type.isArray()) {
                    throw new NoSuchElementException("No object available for " + type.getName()
                            + ": it is no bean of the CDI container, and cannot be made unmanaged");
                }
                Unmanaged.UnmanagedInstance<T> made = new Unmanaged<>(running.getBeanManager(), type).newInstance()
                        .produce()
                        .inject()
                        .postConstruct();
                unmanaged.put(type, made);
                return made.get();
            }
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime '" + scope + "' is closed");
            }
        }

        private static Throwable record(@Nullable Throwable first, Throwable next) {
            if (first == null) {
                return next;
            }
            first.addSuppressed(next);
            return first;
        }
    }

    /** Names a container, for an implementation that names them, as Weld does with {@code containerId}. */
    private static void nameContainer(SeContainerInitializer initializer, String name) {
        Method containerId;
        try {
            containerId = initializer.getClass().getMethod("containerId", String.class);
        } catch (NoSuchMethodException e) {
            return;
        }
        try {
            containerId.invoke(initializer, name);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot name the CDI container " + name, e);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Cannot name the CDI container " + name, e.getCause());
        }
    }

    /**
     * Adds to a lifetime's container the glue classes that are no beans of it, and beans giving what the lifetime
     * and the container were given.
     */
    static final class LifetimeExtension implements Extension {

        private final Set<Class<?>> glueClasses;
        private final Set<Class<?>> givenTypes;
        private final CdiLifetime lifetime;

        private LifetimeExtension(Set<Class<?>> glueClasses, Set<Class<?>> givenTypes, CdiLifetime lifetime) {
            this.glueClasses = glueClasses;
            this.givenTypes = givenTypes;
            this.lifetime = lifetime;
        }

        void afterBeanDiscovery(@Observes AfterBeanDiscovery discovery, BeanManager beans) {
            for (Class<?> glueClass : glueClasses) {
                if (beans.getBeans(glueClass).isEmpty() && !glueClass.isInterface()
                        && !Modifier.isAbstract(glueClass.getModifiers())) {
                    addGlue(discovery, beans, glueClass);
                }
            }
            for (Class<?> type : givenTypes) {
                if (beans.getBeans(type).isEmpty()) {
                    addGiven(discovery, type);
                }
            }
        }

        private static <T> void addGlue(AfterBeanDiscovery discovery, BeanManager beans, Class<T> glueClass) {
            AnnotatedType<T> annotated = beans.createAnnotatedType(glueClass);
            InjectionTarget<T> target = beans.getInjectionTargetFactory(annotated).createInjectionTarget(null);
            discovery.<T>addBean()
                    .read(annotated)
                    .createWith(context -> {
                        T instance = target.produce(context);
                        target.inject(instance, context);
                        target.postConstruct(instance);
                        return instance;
                    })
                    .destroyWith((instance, context) -> {
                        target.preDestroy(instance);
                        target.dispose(instance);
                        context.release();
                    });
        }

        private void addGiven(AfterBeanDiscovery discovery, Class<?> type) {
            discovery.addBean()
                    .beanClass(type)
                    .types(type)
                    .qualifiers(Default.Literal.INSTANCE, Any.Literal.INSTANCE)
                    .scope(Dependent.class)
                    .createWith(context -> {
                        Object given = lifetime.findGivenOpenOrNot(type);
                        if (given == null) {
                            throw new NoSuchElementException("No object available for " + type.getName());
                        }
                        return given;
                    });
        }
    }
}
