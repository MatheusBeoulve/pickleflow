package io.github.pickleflow.injection.micronaut.internal;

import io.github.pickleflow.injection.api.Lifetime;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.exceptions.NoSuchBeanException;
import io.micronaut.context.exceptions.NonUniqueBeanException;
import io.micronaut.context.scope.BeanCreationContext;
import io.micronaut.context.scope.CreatedBean;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanIdentifier;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.github.pickleflow.injection.micronaut.internal.MicronautContainer.validateScope;

/** Thread-safe hierarchical {@link Lifetime} backed by Micronaut's {@link ApplicationContext}. */
public final class MicronautLifetime implements Lifetime {

    /** The lifetime running on this thread, which the PickleFlow scopes resolve their beans in. */
    private static final ThreadLocal<@Nullable MicronautLifetime> ACTIVE_LIFETIME = new ThreadLocal<>();
    private static final ThreadLocal<Set<Class<?>>> CREATING_DYNAMIC = ThreadLocal.withInitial(HashSet::new);

    private final MicronautContainer container;
    final @Nullable MicronautLifetime parent;
    final String scope;
    private final Map<Class<?>, Object> addedInstances = new LinkedHashMap<>();
    private final Map<Class<?>, Object> dynamicInstances = new LinkedHashMap<>();
    private final Map<String, Map<BeanIdentifier, CreatedBean<?>>> scopedBeanMaps = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BeanIdentifier, Object> beanLocks = new ConcurrentHashMap<>();
    private final List<AutoCloseable> dynamicCloseables = new ArrayList<>();
    private final List<AutoCloseable> ownedResources = new ArrayList<>();
    private final Set<MicronautLifetime> children = new LinkedHashSet<>();
    /** The glue objects of this lifetime with {@code @EventListener} methods. */
    final List<Object> listening = new ArrayList<>();
    final Object stateLock = new Object();
    private volatile boolean hasAdded;
    private volatile boolean hasDynamic;
    private volatile boolean hasScoped;
    volatile boolean hasListeners;
    private volatile boolean closed;

    MicronautLifetime(MicronautContainer container, @Nullable MicronautLifetime parent, String scope) {
        this.container = container;
        this.parent = parent;
        this.scope = scope;
    }

    /**
     * Lets {@code glue}, made for {@code lifetime} other than by it, hear the events published while {@code lifetime},
     * or one it encloses, runs on the publishing thread.
     *
     * @throws IllegalArgumentException when {@code lifetime} is not one a {@link MicronautContainer} opened
     */
    public static void listen(Lifetime lifetime, Object glue) {
        Objects.requireNonNull(glue, "glue");
        if (!(lifetime instanceof MicronautLifetime micronaut)) {
            throw new IllegalArgumentException("Not a lifetime of a MicronautObjectContainer: " + lifetime);
        }
        if (!GlueEvents.listens(glue.getClass())) {
            return;
        }
        synchronized (micronaut.stateLock) {
            micronaut.requireOpen();
            micronaut.listening.add(glue);
            micronaut.hasListeners = true;
        }
    }

    /** Delivers {@code event} to the glue listening in the lifetime running on this thread and those enclosing it. */
    public static void dispatch(Object event) {
        for (MicronautLifetime lifetime = ACTIVE_LIFETIME.get(); lifetime != null; lifetime = lifetime.parent) {
            if (!lifetime.hasListeners) {
                continue;
            }
            List<Object> listeners;
            synchronized (lifetime.stateLock) {
                if (lifetime.listening.isEmpty()) {
                    continue;
                }
                listeners = List.copyOf(lifetime.listening);
            }
            for (Object glue : listeners) {
                GlueEvents.deliver(glue, event);
            }
        }
    }

    /** The bean of {@code targetScope} that {@code creationContext} makes, in the lifetime running on this thread. */
    public static <T> T getOrCreate(String targetScope, BeanCreationContext<T> creationContext) {
        MicronautLifetime active = ACTIVE_LIFETIME.get();
        if (active == null) {
            throw new IllegalStateException(
                    "No active PickleFlow lifetime for Micronaut scope '" + targetScope + "'");
        }
        MicronautLifetime target = active.findTarget(targetScope);
        if (target == null) {
            throw new IllegalStateException(
                    "Scope '" + targetScope + "' is not active in lifetime '" + active.scope + "'");
        }
        return target.getOrCreateScopedBean(targetScope, creationContext);
    }

    /** Removes and closes the bean {@code identifier} of {@code targetScope}, in the lifetime running on this thread. */
    @SuppressWarnings("unchecked")
    public static <T> Optional<T> remove(String targetScope, BeanIdentifier identifier) {
        MicronautLifetime active = ACTIVE_LIFETIME.get();
        if (active == null) {
            return Optional.empty();
        }
        MicronautLifetime target = active.findTarget(targetScope);
        if (target == null) {
            return Optional.empty();
        }
        CreatedBean<?> removed = target.removeScopedBean(targetScope, identifier);
        if (removed == null) {
            return Optional.empty();
        }
        removed.close();
        return Optional.of((T) removed.bean());
    }

    private Map<BeanIdentifier, CreatedBean<?>> scopeMap(String targetScope) {
        return scopedBeanMaps.computeIfAbsent(targetScope, ignored -> new LinkedHashMap<>());
    }

    @SuppressWarnings({"unchecked", "SynchronizationOnLocalVariableOrMethodParameter"})
    <T> T getOrCreateScopedBean(String targetScope, BeanCreationContext<T> creationContext) {
        BeanIdentifier id = creationContext.id();
        synchronized (stateLock) {
            requireOpen();
            CreatedBean<?> existing = scopeMap(targetScope).get(id);
            if (existing != null) {
                return (T) existing.bean();
            }
        }
        Object beanLock = beanLocks.computeIfAbsent(id, ignored -> new Object());
        synchronized (beanLock) {
            synchronized (stateLock) {
                requireOpen();
                CreatedBean<?> existing = scopeMap(targetScope).get(id);
                if (existing != null) {
                    return (T) existing.bean();
                }
            }
            CreatedBean<T> created = creationContext.create();
            synchronized (stateLock) {
                if (closed) {
                    IllegalStateException closedEx = new IllegalStateException(
                            "Lifetime for scope '" + scope + "' is already closed");
                    try {
                        closeCreatedBean(created);
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable closing) {
                        closedEx.addSuppressed(closing);
                    }
                    throw closedEx;
                }
                Map<BeanIdentifier, CreatedBean<?>> map = scopeMap(targetScope);
                map.put(id, created);
                hasScoped = true;
                return created.bean();
            }
        }
    }

    @Nullable CreatedBean<?> removeScopedBean(String targetScope, BeanIdentifier identifier) {
        synchronized (stateLock) {
            Map<BeanIdentifier, CreatedBean<?>> map = scopedBeanMaps.get(targetScope);
            return map != null ? map.remove(identifier) : null;
        }
    }

    @Nullable MicronautLifetime findTarget(String targetScope) {
        for (MicronautLifetime current = this; current != null; current = current.parent) {
            if (current.scope.equals(targetScope)) {
                return current;
            }
        }
        return null;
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
        Object dynamic = findDynamic(type);
        if (dynamic != null) {
            return type.cast(dynamic);
        }
        Object scoped = findScoped(type);
        if (scoped != null) {
            return type.cast(scoped);
        }
        Object root = findRootInstance(type);
        if (root != null) {
            return type.cast(root);
        }
        Class<?> glueType = container.findDynamicGlueClass(type);
        if (glueType != null) {
            return type.cast(getOrCreateDynamic(glueType));
        }
        BeanDefinition<T> unscoped = container.unscopedClassDefinition(type);
        if (unscoped != null) {
            return type.cast(getOrCreateUnscoped(unscoped));
        }
        try (Scope ignored = enter()) {
            return container.context.getBean(type);
        } catch (NonUniqueBeanException e) {
            throw new IllegalStateException("Multiple Micronaut beans match " + type.getName(), e);
        } catch (NoSuchBeanException e) {
            throw new NoSuchElementException("No Micronaut bean available for " + type.getName(), e);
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
        Object dynamic = findDynamic(type);
        if (dynamic != null) {
            return Optional.of(type.cast(dynamic));
        }
        Object scoped = findScoped(type);
        if (scoped != null) {
            return Optional.of(type.cast(scoped));
        }
        Object root = findRootInstance(type);
        if (root != null) {
            return Optional.of(type.cast(root));
        }
        return container.findSingleton(type);
    }

    @Override
    public Scope enter() {
        requireOpen();
        MicronautLifetime previous = ACTIVE_LIFETIME.get();
        ACTIVE_LIFETIME.set(this);
        return new Scope() {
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
            MicronautLifetime child = new MicronautLifetime(container, this, valid);
            children.add(child);
            return child;
        }
    }

    @Override
    public void close() {
        List<MicronautLifetime> openChildren;
        List<CreatedBean<?>> createdBeansSnapshot;
        List<AutoCloseable> dynamicSnapshot;
        List<AutoCloseable> owned;
        synchronized (stateLock) {
            if (closed) {
                return;
            }
            closed = true;
            openChildren = new ArrayList<>(children);
            createdBeansSnapshot = new ArrayList<>();
            for (Map<BeanIdentifier, CreatedBean<?>> map : scopedBeanMaps.values()) {
                createdBeansSnapshot.addAll(map.values());
                map.clear();
            }
            dynamicSnapshot = new ArrayList<>(dynamicCloseables);
            owned = new ArrayList<>(ownedResources);
            children.clear();
            listening.clear();
            addedInstances.clear();
            dynamicInstances.clear();
            dynamicCloseables.clear();
            scopedBeanMaps.clear();
            beanLocks.clear();
            ownedResources.clear();
        }
        if (parent != null) {
            parent.removeChild(this);
        }
        Throwable first = null;
        for (MicronautLifetime child : openChildren) {
            try {
                child.close();
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        Collections.reverse(dynamicSnapshot);
        for (AutoCloseable closeable : dynamicSnapshot) {
            try {
                closeable.close();
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        Collections.reverse(createdBeansSnapshot);
        for (CreatedBean<?> created : createdBeansSnapshot) {
            try {
                closeCreatedBean(created);
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        Collections.reverse(owned);
        for (AutoCloseable resource : owned) {
            try {
                resource.close();
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        if (parent == null && container.closeContextOnRunClose && "run".equals(scope)) {
            try {
                if (container.context.isRunning()) {
                    container.context.close();
                }
            } catch (Throwable e) {
                first = recordFailure(first, e);
            }
        }
        rethrowIfFailed(first);
    }

    private static void closeCreatedBean(CreatedBean<?> created) throws Exception {
        created.close();
        if (created.definition().getPreDestroyMethods().isEmpty()
                && created.bean() instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }

    private void removeChild(MicronautLifetime child) {
        synchronized (stateLock) {
            children.remove(child);
        }
    }

    private Object getOrCreateDynamic(Class<?> glueType) {
        return getOrCreate(glueType, () -> instantiateDynamic(glueType),
                created -> created instanceof AutoCloseable closeable ? closeable : null);
    }

    /**
     * The object of {@code definition} this lifetime made, made now if it made none: a class Micronaut has a bean
     * definition of, with no scope, made for each injection, lives as glue does, one in the lifetime that
     * resolves it, destroyed when it closes.
     */
    private <T> Object getOrCreateUnscoped(BeanDefinition<T> definition) {
        return getOrCreate(definition.getBeanType(), () -> container.context.getBean(definition),
                created -> () -> destroyUnscoped(definition, created));
    }

    private void destroyUnscoped(BeanDefinition<?> definition, Object created) throws Exception {
        container.context.destroyBean(created);
        if (definition.getPreDestroyMethods().isEmpty() && created instanceof AutoCloseable closeable) {
            closeable.close();
        }
    }

    /**
     * The object this lifetime holds for {@code key}, else one {@code make} makes, disposed of by what
     * {@code disposer} gives for it, if anything.
     */
    @SuppressWarnings("try") // enter() binds ACTIVE_LIFETIME while resolving constructor arguments
    private Object getOrCreate(Class<?> key, Supplier<Object> make,
                               Function<Object, @Nullable AutoCloseable> disposer) {
        synchronized (stateLock) {
            requireOpen();
            Object existing = dynamicInstances.get(key);
            if (existing != null) {
                return existing;
            }
        }
        Object created;
        try (Scope ignored = enter()) {
            created = make.get();
        }
        AutoCloseable disposal = disposer.apply(created);
        synchronized (stateLock) {
            if (closed) {
                IllegalStateException closedEx = new IllegalStateException(
                        "Lifetime for scope '" + scope + "' is already closed");
                if (disposal != null) {
                    try {
                        disposal.close();
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable closing) {
                        closedEx.addSuppressed(closing);
                    }
                }
                throw closedEx;
            }
            Object race = dynamicInstances.get(key);
            if (race != null) {
                if (disposal != null) {
                    try {
                        disposal.close();
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable ignored) {
                        // loser of race; caller receives winning instance
                    }
                }
                return race;
            }
            dynamicInstances.put(key, created);
            hasDynamic = true;
            if (disposal != null) {
                dynamicCloseables.add(disposal);
            }
            if (GlueEvents.listens(created.getClass())) {
                listening.add(created);
                hasListeners = true;
            }
            return created;
        }
    }

    private Object instantiateDynamic(Class<?> glueType) {
        Set<Class<?>> creating = CREATING_DYNAMIC.get();
        if (!creating.add(glueType)) {
            throw new IllegalStateException(
                    "Circular dependency detected while creating glue class " + glueType.getName());
        }
        try {
            Constructor<?> constructor = selectConstructor(glueType);
            Class<?>[] paramTypes = constructor.getParameterTypes();
            Object[] args = new Object[paramTypes.length];
            for (int i = 0; i < paramTypes.length; i++) {
                args[i] = getInstance(paramTypes[i]);
            }
            try {
                constructor.setAccessible(true);
                return constructor.newInstance(args);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("Failed creating glue instance " + glueType.getName(), cause);
            } catch (ReflectiveOperationException e) {
                throw new IllegalArgumentException("Cannot instantiate glue class " + glueType.getName(), e);
            }
        } finally {
            creating.remove(glueType);
            if (creating.isEmpty()) {
                CREATING_DYNAMIC.remove();
            }
        }
    }

    private static Constructor<?> selectConstructor(Class<?> glueType) {
        Constructor<?>[] declared = glueType.getDeclaredConstructors();
        List<Constructor<?>> injected = new ArrayList<>();
        for (Constructor<?> ctor : declared) {
            if (ctor.isAnnotationPresent(Inject.class)) {
                injected.add(ctor);
            }
        }
        if (injected.size() == 1) {
            return injected.get(0);
        }
        if (injected.size() > 1) {
            throw new IllegalArgumentException(
                    "Glue class declares multiple @Inject constructors: " + glueType.getName());
        }
        if (declared.length == 1) {
            return declared[0];
        }
        try {
            return glueType.getDeclaredConstructor();
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(
                    "Glue class has multiple constructors and none annotated with @Inject or no-arg: "
                            + glueType.getName(), e);
        }
    }

    private @Nullable Object findAdded(Class<?> type) {
        for (MicronautLifetime current = this; current != null; current = current.parent) {
            if (!current.hasAdded) {
                continue;
            }
            Object match = findUniqueAssignableByKey(current.addedInstances, type, current.stateLock);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private @Nullable Object findDynamic(Class<?> type) {
        for (MicronautLifetime current = this; current != null; current = current.parent) {
            if (!current.hasDynamic) {
                continue;
            }
            Object match = findUniqueAssignableByKey(current.dynamicInstances, type, current.stateLock);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private @Nullable Object findScoped(Class<?> type) {
        for (MicronautLifetime current = this; current != null; current = current.parent) {
            if (!current.hasScoped) {
                continue;
            }
            Object match = findUniqueInScopeMaps(current.scopedBeanMaps, type, current.stateLock);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private @Nullable Object findRootInstance(Class<?> type) {
        if (!container.hasRootInstances) {
            return null;
        }
        return findUniqueAssignableByKey(container.rootInstances, type, container.lock);
    }

    @SuppressWarnings({"ReferenceEquality", "SynchronizationOnLocalVariableOrMethodParameter"})
    private static @Nullable Object findUniqueInScopeMaps(Map<String, Map<BeanIdentifier, CreatedBean<?>>> maps,
                                                          Class<?> wanted, Object guard) {
        Object found = null;
        synchronized (guard) {
            for (Map<BeanIdentifier, CreatedBean<?>> map : maps.values()) {
                for (CreatedBean<?> created : map.values()) {
                    Object value = created.bean();
                    if (wanted.isInstance(value)) {
                        if (found != null && found != value) {
                            throw new IllegalStateException("Multiple instances match " + wanted.getName());
                        }
                        found = value;
                    }
                }
            }
        }
        return found;
    }

    @SuppressWarnings("SynchronizationOnLocalVariableOrMethodParameter")
    private static @Nullable Object findUniqueAssignableByKey(Map<Class<?>, Object> map, Class<?> wanted,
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

    void requireOpen() {
        if (closed) {
            throw new IllegalStateException("Lifetime for scope '" + scope + "' is already closed");
        }
    }

    @SuppressWarnings("ReferenceEquality")
    private static Throwable recordFailure(@Nullable Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }

    private static void rethrowIfFailed(@Nullable Throwable first) {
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
            throw new IllegalStateException("Failed closing lifetime beans", first);
        }
    }
}
