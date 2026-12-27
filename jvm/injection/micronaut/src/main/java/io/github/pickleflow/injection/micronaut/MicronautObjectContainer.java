package io.github.pickleflow.injection.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.context.exceptions.NoSuchBeanException;
import io.micronaut.context.exceptions.NonUniqueBeanException;
import io.micronaut.context.scope.BeanCreationContext;
import io.micronaut.context.scope.CreatedBean;
import io.micronaut.context.scope.CustomScope;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanIdentifier;
import io.micronaut.inject.ExecutableMethod;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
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

/**
 * {@link ObjectContainer} backed by a Micronaut {@link ApplicationContext}.
 *
 * <p>Supports PickleFlow's hierarchical scopes ({@link RunScoped}, {@link FeatureScoped}, {@link RuleScoped}, and
 * {@link ScenarioScoped}) via compile-time-registered Micronaut {@code CustomScope} singletons. Because Micronaut
 * performs dependency injection at compile time, glue classes passed to {@link #addClass(Class)} that already have a
 * generated {@link BeanDefinition} are resolved through the {@link ApplicationContext}, while plain unannotated glue
 * classes are instantiated per active lifetime via constructor injection against the lifetime and Micronaut context.
 * A class whose bean definition has no scope, as one with only an {@code @Inject} constructor, which Micronaut would
 * make again for each lookup, lives as glue too: one in the lifetime that resolves it, destroyed when it closes.</p>
 */
public final class MicronautObjectContainer implements ObjectContainer {

    private static final Set<String> KNOWN_SCOPES = Set.of("run", "feature", "rule", "scenario");
    private static final ThreadLocal<@Nullable MicronautLifetime> ACTIVE_LIFETIME = new ThreadLocal<>();
    private static final ThreadLocal<Set<Class<?>>> CREATING_DYNAMIC = ThreadLocal.withInitial(HashSet::new);

    private final ApplicationContext context;
    private final boolean closeContextOnRunClose;
    private final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    private final Set<Class<?>> dynamicGlueClasses = new LinkedHashSet<>();
    private final Object lock = new Object();
    private volatile boolean hasRootInstances;
    private volatile boolean opened;

    /**
     * Wraps an existing running {@link ApplicationContext} without closing it when the run finishes.
     *
     * @param context running Micronaut application context
     */
    public MicronautObjectContainer(ApplicationContext context) {
        this(context, false);
    }

    /**
     * Wraps an existing running {@link ApplicationContext}.
     *
     * @param context                running Micronaut application context
     * @param closeContextOnRunClose whether closing the {@code run} lifetime also closes {@code context}
     */
    public MicronautObjectContainer(ApplicationContext context, boolean closeContextOnRunClose) {
        this.context = Objects.requireNonNull(context, "context");
        this.closeContextOnRunClose = closeContextOnRunClose;
    }

    /**
     * Starts a standalone {@link ApplicationContext} for {@code environments}, closed automatically when the
     * {@code run} lifetime closes.
     *
     * @param environments Micronaut environment names
     * @return new container managing its own context
     */
    public static MicronautObjectContainer standalone(String... environments) {
        Objects.requireNonNull(environments, "environments");
        ApplicationContext context = ApplicationContext.builder()
                .deduceEnvironment(false)
                .environments(environments)
                .start();
        return new MicronautObjectContainer(context, true);
    }

    @Override
    public void addClass(Class<?> glueClass) {
        Objects.requireNonNull(glueClass, "glueClass");
        synchronized (lock) {
            requireNotOpened();
            if (glueClass.isInterface() || Modifier.isAbstract(glueClass.getModifiers())) {
                throw new IllegalArgumentException("Glue class must be concrete: " + glueClass.getName());
            }
            if (glueClass.getDeclaredConstructors().length == 0) {
                throw new IllegalArgumentException("Glue class has no constructor: " + glueClass.getName());
            }
            if (hasExactBeanDefinition(glueClass)) {
                return;
            }
            dynamicGlueClasses.add(glueClass);
        }
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (lock) {
            requireNotOpened();
            rootInstances.put(type, instance);
            hasRootInstances = true;
        }
    }

    @Override
    public Lifetime open(String scope) {
        String valid = validateScope(scope);
        synchronized (lock) {
            opened = true;
        }
        return new MicronautLifetime(this, null, valid);
    }

    private boolean hasExactBeanDefinition(Class<?> glueClass) {
        for (BeanDefinition<?> definition : context.getBeanDefinitions(glueClass)) {
            if (glueClass.equals(definition.getBeanType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The bean definition {@code type} itself declares when it has no scope: Micronaut makes one for each injection,
     * as it does for a class whose only annotation is {@code @Inject} on its constructor, so its glue lives in the
     * lifetime that resolves it instead. A factory's product, or a bean of an explicit scope, is the context's.
     */
    private <T> @Nullable BeanDefinition<T> unscopedClassDefinition(Class<T> type) {
        BeanDefinition<T> found = null;
        for (BeanDefinition<T> definition : context.getBeanDefinitions(type)) {
            if (type.equals(definition.getBeanType())) {
                if (found != null) {
                    return null;
                }
                found = definition;
            }
        }
        if (found == null || found.isSingleton() || found.getScope().isPresent()
                || !found.getDeclaringType().map(type::equals).orElse(true)) {
            return null;
        }
        return found;
    }

    private <T> Optional<T> findSingleton(Class<T> type) {
        BeanDefinition<T> selected = null;
        boolean ambiguous = false;
        BeanDefinition<T> primary = null;
        for (BeanDefinition<T> def : context.getBeanDefinitions(type)) {
            if (!def.isSingleton()) {
                continue;
            }
            if (selected == null) {
                selected = def;
            } else {
                ambiguous = true;
            }
            if (def.isPrimary()) {
                if (primary != null) {
                    throw new IllegalStateException("Multiple Micronaut singleton beans match " + type.getName());
                }
                primary = def;
            }
        }
        if (selected == null) {
            return Optional.empty();
        }
        if (ambiguous) {
            if (primary == null) {
                throw new IllegalStateException("Multiple Micronaut singleton beans match " + type.getName());
            }
            selected = primary;
        }
        return Optional.of(context.getBean(selected));
    }

    private @Nullable Class<?> findDynamicGlueClass(Class<?> wanted) {
        synchronized (lock) {
            if (dynamicGlueClasses.contains(wanted)) {
                return wanted;
            }
            Class<?> found = null;
            for (Class<?> candidate : dynamicGlueClasses) {
                if (wanted.isAssignableFrom(candidate)) {
                    if (found != null) {
                        throw new IllegalStateException("Multiple glue classes match " + wanted.getName());
                    }
                    found = candidate;
                }
            }
            return found;
        }
    }

    private void requireNotOpened() {
        if (opened) {
            throw new IllegalStateException("Cannot modify container after a lifetime has been opened");
        }
    }

    private static String validateScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        if (!KNOWN_SCOPES.contains(scope)) {
            throw new IllegalArgumentException("Unknown scope '" + scope + "'");
        }
        return scope;
    }

    /**
     * Lets {@code glue}, made for {@code lifetime} other than by it, hear through its {@code @EventListener} methods the
     * events published while {@code lifetime}, or one it encloses, runs on the publishing thread, as glue the lifetime
     * makes does; until the lifetime closes.
     *
     * @param lifetime a lifetime a {@link MicronautObjectContainer} opened
     * @param glue     a glue object made for the lifetime
     * @throws IllegalArgumentException when {@code lifetime} is not one a {@link MicronautObjectContainer} opened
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

    /**
     * Delivers an event to the glue objects listening in the lifetime running on the publishing thread and the
     * lifetimes enclosing it: a step class's {@code @EventListener} methods hear the events of its own scenario.
     */
    @Singleton
    public static final class GlueEventDispatcher implements ApplicationEventListener<Object> {

        /** Creates the dispatcher bean. */
        public GlueEventDispatcher() {}

        @Override
        public void onApplicationEvent(Object event) {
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
    }

    /**
     * Silences the listeners Micronaut generates for the {@code @EventListener} methods of glue classes without a
     * scope: each calls an object of its own, made for it, not the scenario's, which {@link GlueEventDispatcher}
     * delivers to.
     */
    @Singleton
    @SuppressWarnings("rawtypes") // Micronaut matches the listener type raw
    public static final class GlueListenerSilencer implements BeanCreatedEventListener<ApplicationEventListener> {

        private final BeanContext context;

        /**
         * @param context the context whose listeners are silenced
         */
        public GlueListenerSilencer(BeanContext context) {
            this.context = context;
        }

        @Override
        public ApplicationEventListener onCreated(BeanCreatedEvent<ApplicationEventListener> event) {
            for (ExecutableMethod<?, ?> method : event.getBeanDefinition().getExecutableMethods()) {
                Optional<Class> adapted = method.classValue(GlueEvents.ADAPTER, "adaptedBean");
                if (adapted.isPresent() && isUnscopedGlue(adapted.get())) {
                    return GlueEvents.SILENT;
                }
            }
            return event.getBean();
        }

        private boolean isUnscopedGlue(Class<?> type) {
            if (!GlueEvents.isGlue(type)) {
                return false;
            }
            Optional<? extends BeanDefinition<?>> definition = context.findBeanDefinition(type);
            return definition.isPresent() && !definition.get().isSingleton() && definition.get().getScope().isEmpty();
        }
    }

    abstract static class LifetimeCustomScope<A extends Annotation> implements CustomScope<A> {

        private final Class<A> annotationType;
        private final String targetScope;

        LifetimeCustomScope(Class<A> annotationType, String targetScope) {
            this.annotationType = annotationType;
            this.targetScope = targetScope;
        }

        @Override
        public Class<A> annotationType() {
            return annotationType;
        }

        @Override
        public <T> T getOrCreate(BeanCreationContext<T> creationContext) {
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

        @Override
        @SuppressWarnings("unchecked")
        public <T> Optional<T> remove(BeanIdentifier identifier) {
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
    }

    /**
     * Micronaut {@code CustomScope} backing {@link RunScoped}.
     */
    @Singleton
    public static final class RunLifetimeScope extends LifetimeCustomScope<RunScoped> {
        /** Creates the {@code run} custom scope bean. */
        public RunLifetimeScope() {
            super(RunScoped.class, "run");
        }
    }

    /**
     * Micronaut {@code CustomScope} backing {@link FeatureScoped}.
     */
    @Singleton
    public static final class FeatureLifetimeScope extends LifetimeCustomScope<FeatureScoped> {
        /** Creates the {@code feature} custom scope bean. */
        public FeatureLifetimeScope() {
            super(FeatureScoped.class, "feature");
        }
    }

    /**
     * Micronaut {@code CustomScope} backing {@link RuleScoped}.
     */
    @Singleton
    public static final class RuleLifetimeScope extends LifetimeCustomScope<RuleScoped> {
        /** Creates the {@code rule} custom scope bean. */
        public RuleLifetimeScope() {
            super(RuleScoped.class, "rule");
        }
    }

    /**
     * Micronaut {@code CustomScope} backing {@link ScenarioScoped}.
     */
    @Singleton
    public static final class ScenarioLifetimeScope extends LifetimeCustomScope<ScenarioScoped> {
        /** Creates the {@code scenario} custom scope bean. */
        public ScenarioLifetimeScope() {
            super(ScenarioScoped.class, "scenario");
        }
    }

    /** Thread-safe hierarchical {@link Lifetime} backed by Micronaut's {@link ApplicationContext}. */
    private static final class MicronautLifetime implements Lifetime {

        private final MicronautObjectContainer container;
        private final @Nullable MicronautLifetime parent;
        private final String scope;
        private final Map<Class<?>, Object> addedInstances = new LinkedHashMap<>();
        private final Map<Class<?>, Object> dynamicInstances = new LinkedHashMap<>();
        private final Map<String, Map<BeanIdentifier, CreatedBean<?>>> scopedBeanMaps = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<BeanIdentifier, Object> beanLocks = new ConcurrentHashMap<>();
        private final List<AutoCloseable> dynamicCloseables = new ArrayList<>();
        private final List<AutoCloseable> ownedResources = new ArrayList<>();
        private final Set<MicronautLifetime> children = new LinkedHashSet<>();
        /** The glue objects of this lifetime with {@code @EventListener} methods. */
        private final List<Object> listening = new ArrayList<>();
        private final Object stateLock = new Object();
        private volatile boolean hasAdded;
        private volatile boolean hasDynamic;
        private volatile boolean hasScoped;
        private volatile boolean hasListeners;
        private volatile boolean closed;

        private MicronautLifetime(MicronautObjectContainer container, @Nullable MicronautLifetime parent,
                                  String scope) {
            this.container = container;
            this.parent = parent;
            this.scope = scope;
        }

        private Map<BeanIdentifier, CreatedBean<?>> scopeMap(String targetScope) {
            return scopedBeanMaps.computeIfAbsent(targetScope, ignored -> new LinkedHashMap<>());
        }

        @SuppressWarnings({"unchecked", "SynchronizationOnLocalVariableOrMethodParameter"})
        private <T> T getOrCreateScopedBean(String targetScope, BeanCreationContext<T> creationContext) {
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

        private @Nullable CreatedBean<?> removeScopedBean(String targetScope, BeanIdentifier identifier) {
            synchronized (stateLock) {
                Map<BeanIdentifier, CreatedBean<?>> map = scopedBeanMaps.get(targetScope);
                return map != null ? map.remove(identifier) : null;
            }
        }

        private @Nullable MicronautLifetime findTarget(String targetScope) {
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

        private void requireOpen() {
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
}
