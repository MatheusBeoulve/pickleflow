package io.github.pickleflow.injection.spring;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;

import java.lang.reflect.Modifier;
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
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link ObjectContainer} backed by a Spring {@link ConfigurableApplicationContext}.
 *
 * <p>Registers PickleFlow's hierarchical scopes ({@link #RUN_SCOPE}, {@link #FEATURE_SCOPE}, {@link #RULE_SCOPE},
 * {@link #SCENARIO_SCOPE}, and {@link #CURRENT_SCOPE}) on the backing bean factory. Glue classes registered via
 * {@link #addClass(Class)} default to {@link #CURRENT_SCOPE} unless annotated with an explicit Spring
 * {@link org.springframework.context.annotation.Scope @Scope} or {@link Singleton}.</p>
 */
public final class SpringObjectContainer implements ObjectContainer {

    /** Spring scope name bound to the {@code run} lifetime. */
    public static final String RUN_SCOPE = "pickleflow-run";
    /** Spring scope name bound to a {@code feature} lifetime. */
    public static final String FEATURE_SCOPE = "pickleflow-feature";
    /** Spring scope name bound to a {@code rule} lifetime. */
    public static final String RULE_SCOPE = "pickleflow-rule";
    /** Spring scope name bound to a {@code scenario} lifetime. */
    public static final String SCENARIO_SCOPE = "pickleflow-scenario";
    /** Spring scope name bound to whichever lifetime resolves the bean. */
    public static final String CURRENT_SCOPE = "pickleflow-current";

    private static final Set<String> KNOWN_SCOPES = Set.of("run", "feature", "rule", "scenario");
    private static final ThreadLocal<@Nullable SpringLifetime> ACTIVE_LIFETIME = new ThreadLocal<>();
    /**
     * What PickleFlow keeps of each bean factory its containers share: the types it registered resolvable dependencies
     * for, each once, and the containers running on it, whose root instances those resolve to outside any lifetime.
     */
    private static final Map<ConfigurableListableBeanFactory, SharedFactory> SHARED_FACTORIES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private final ConfigurableApplicationContext context;
    private final boolean closeContextOnRunClose;
    private final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    private final SharedFactory shared;
    private final Object lock = new Object();
    private volatile boolean opened;
    /** How many of this container's root lifetimes are open: while any is, it is running on its bean factory. */
    private int openRoots;

    /**
     * Wraps an existing refreshed {@link ConfigurableApplicationContext} without closing it when the run finishes.
     *
     * @param context active Spring application context
     */
    public SpringObjectContainer(ConfigurableApplicationContext context) {
        this(context, false);
    }

    /**
     * Wraps an existing refreshed {@link ConfigurableApplicationContext}.
     *
     * @param context                active Spring application context
     * @param closeContextOnRunClose whether closing the {@code run} lifetime also closes {@code context}
     */
    public SpringObjectContainer(ConfigurableApplicationContext context, boolean closeContextOnRunClose) {
        this.context = Objects.requireNonNull(context, "context");
        this.closeContextOnRunClose = closeContextOnRunClose;
        registerScopes(context.getBeanFactory());
        this.shared = SHARED_FACTORIES.computeIfAbsent(context.getBeanFactory(), factory -> new SharedFactory());
    }

    /**
     * Creates and refreshes an {@link AnnotationConfigApplicationContext} for {@code configurationClasses}, closed
     * automatically when the {@code run} lifetime closes.
     *
     * @param configurationClasses Spring {@code @Configuration} / component classes
     * @return new container managing its own context
     */
    public static SpringObjectContainer standalone(Class<?>... configurationClasses) {
        Objects.requireNonNull(configurationClasses, "configurationClasses");
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        if (configurationClasses.length > 0) {
            context.register(configurationClasses);
        }
        context.refresh();
        return new SpringObjectContainer(context, true);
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
            ConfigurableListableBeanFactory beanFactory = context.getBeanFactory();
            String beanName = "pickleflow.glue." + glueClass.getName();
            if (beanFactory.containsBeanDefinition(beanName) || hasExactBeanType(beanFactory, glueClass)) {
                return;
            }
            if (!(beanFactory instanceof BeanDefinitionRegistry registry)) {
                throw new IllegalArgumentException(
                        "Backing BeanFactory does not support BeanDefinitionRegistry: " + beanFactory.getClass().getName());
            }
            RootBeanDefinition definition = new RootBeanDefinition(glueClass);
            definition.setScope(resolveScopeName(glueClass));
            definition.setDestroyMethodName(AbstractBeanDefinition.INFER_METHOD);
            registry.registerBeanDefinition(beanName, definition);
        }
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (lock) {
            requireNotOpened();
            rootInstances.put(type, instance);
            ensureResolvableDependency(type);
        }
    }

    @Override
    public Lifetime open(String scope) {
        String valid = validateScope(scope);
        synchronized (lock) {
            opened = true;
            if (openRoots++ == 0) {
                shared.running.add(this);
            }
        }
        return new SpringLifetime(this, null, valid);
    }

    /**
     * Registers PickleFlow's custom Spring scopes ({@link #RUN_SCOPE}, {@link #FEATURE_SCOPE}, {@link #RULE_SCOPE},
     * {@link #SCENARIO_SCOPE}, and {@link #CURRENT_SCOPE}) on {@code beanFactory}, leaving any of them that PickleFlow
     * already registered there in place: the scopes are stateless, and Spring's scope registry is not safe to write
     * while other threads resolve beans through it.
     *
     * @param beanFactory target Spring bean factory
     */
    public static void registerScopes(ConfigurableListableBeanFactory beanFactory) {
        Objects.requireNonNull(beanFactory, "beanFactory");
        registerScope(beanFactory, RUN_SCOPE, "run");
        registerScope(beanFactory, FEATURE_SCOPE, "feature");
        registerScope(beanFactory, RULE_SCOPE, "rule");
        registerScope(beanFactory, SCENARIO_SCOPE, "scenario");
        registerScope(beanFactory, CURRENT_SCOPE, null);
    }

    private static void registerScope(ConfigurableListableBeanFactory beanFactory, String name,
                                      @Nullable String targetScope) {
        if (!(beanFactory.getRegisteredScope(name) instanceof LifetimeScope)) {
            beanFactory.registerScope(name, new LifetimeScope(targetScope));
        }
    }

    private static boolean hasExactBeanType(ConfigurableListableBeanFactory beanFactory, Class<?> glueClass) {
        for (String name : beanFactory.getBeanNamesForType(glueClass, true, false)) {
            if (glueClass.equals(beanFactory.getType(name, false))) {
                return true;
            }
        }
        return false;
    }

    private void closeRoot() {
        synchronized (lock) {
            if (--openRoots == 0) {
                shared.running.remove(this);
            }
        }
    }

    /**
     * Makes {@code type} injectable into Spring beans, once for the bean factory however many containers share it: a
     * factory capturing one container would leave every bean resolving that container's objects, the last registered.
     */
    private void ensureResolvableDependency(Class<?> type) {
        if (shared.registered.add(type)) {
            ObjectFactory<?> factory = () -> resolveDynamic(shared, type);
            context.getBeanFactory().registerResolvableDependency(type, factory);
        }
    }

    /**
     * {@code type} for a bean being made: what the active lifetime or those around it were given, else what its own
     * container was; outside any lifetime, what the containers running on the bean factory were given, when that is one
     * object.
     */
    @SuppressWarnings("ReferenceEquality") // the same instance, held by several running containers
    private static Object resolveDynamic(SharedFactory shared, Class<?> type) {
        SpringLifetime active = ACTIVE_LIFETIME.get();
        if (active != null) {
            Object added = active.findAdded(type);
            if (added != null) {
                return added;
            }
            Object root = SpringLifetime.findUniqueAssignableByKey(
                    active.container.rootInstances, type, active.container.lock);
            if (root != null) {
                return root;
            }
            throw new NoSuchElementException("No object available for " + type.getName());
        }
        Object found = null;
        for (SpringObjectContainer running : shared.running) {
            Object root = SpringLifetime.findUniqueAssignableByKey(running.rootInstances, type, running.lock);
            if (root != null && found != null && root != found) {
                throw new IllegalStateException("Runs sharing this Spring context each hold a different "
                        + type.getName() + ": resolve it inside one of their lifetimes");
            }
            if (root != null) {
                found = root;
            }
        }
        if (found == null) {
            throw new NoSuchElementException("No object available for " + type.getName());
        }
        return found;
    }

    /** What PickleFlow keeps of one bean factory, shared by every container on it. */
    private static final class SharedFactory {
        private final Set<Class<?>> registered = ConcurrentHashMap.newKeySet();
        private final Set<SpringObjectContainer> running = ConcurrentHashMap.newKeySet();
    }

    /**
     * The singleton bean of {@code type}, the primary one when several match; never a bean of a narrower scope, which
     * looking it up would create.
     */
    private <T> Optional<T> findSingleton(Class<T> type) {
        ConfigurableListableBeanFactory beanFactory = context.getBeanFactory();
        List<String> names = List.of(beanFactory.getBeanNamesForType(type, false, false));
        if (names.size() > 1) {
            List<String> primary = names.stream()
                    .filter(name -> beanFactory.containsBeanDefinition(name)
                            && beanFactory.getBeanDefinition(name).isPrimary())
                    .toList();
            if (primary.size() != 1) {
                throw new IllegalStateException("Multiple Spring beans match " + type.getName() + ": " + names);
            }
            names = primary;
        }
        return names.isEmpty() ? Optional.empty() : Optional.of(type.cast(beanFactory.getBean(names.get(0))));
    }

    private static String resolveScopeName(Class<?> glueClass) {
        org.springframework.context.annotation.Scope springScope =
                AnnotatedElementUtils.findMergedAnnotation(glueClass, org.springframework.context.annotation.Scope.class);
        if (springScope != null && !springScope.value().isBlank()) {
            return springScope.value();
        }
        if (glueClass.isAnnotationPresent(Singleton.class)) {
            return BeanDefinition.SCOPE_SINGLETON;
        }
        return CURRENT_SCOPE;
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

    /** Spring {@link org.springframework.beans.factory.config.Scope} backed by {@link #ACTIVE_LIFETIME}. */
    private static final class LifetimeScope implements org.springframework.beans.factory.config.Scope {

        private final @Nullable String targetScope;

        private LifetimeScope(@Nullable String targetScope) {
            this.targetScope = targetScope;
        }

        @Override
        public Object get(String name, ObjectFactory<?> objectFactory) {
            SpringLifetime active = ACTIVE_LIFETIME.get();
            if (active == null) {
                throw new IllegalStateException("No active PickleFlow lifetime for Spring bean '" + name + "'");
            }
            return active.resolveTarget(targetScope).getOrCreateBean(name, objectFactory);
        }

        @Override
        public @Nullable Object remove(String name) {
            SpringLifetime active = ACTIVE_LIFETIME.get();
            if (active == null) {
                return null;
            }
            return active.resolveTarget(targetScope).removeBean(name);
        }

        @Override
        public void registerDestructionCallback(String name, Runnable callback) {
            SpringLifetime active = ACTIVE_LIFETIME.get();
            if (active != null) {
                active.resolveTarget(targetScope).registerDestruction(name, callback);
            }
        }

        @Override
        public @Nullable Object resolveContextualObject(String key) {
            return null;
        }

        @Override
        public @Nullable String getConversationId() {
            SpringLifetime active = ACTIVE_LIFETIME.get();
            return active != null ? active.resolveTarget(targetScope).scope : null;
        }
    }

    /** Thread-safe hierarchical {@link Lifetime} backed by Spring's {@link ConfigurableApplicationContext}. */
    private static final class SpringLifetime implements Lifetime {

        private final SpringObjectContainer container;
        private final @Nullable SpringLifetime parent;
        private final String scope;
        private final Map<Class<?>, Object> addedInstances = new LinkedHashMap<>();
        private final Map<String, Object> scopedBeans = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Object> beanLocks = new ConcurrentHashMap<>();
        private final List<String> creationOrder = new ArrayList<>();
        private final Map<String, Runnable> destructionCallbacks = new LinkedHashMap<>();
        private final List<AutoCloseable> ownedResources = new ArrayList<>();
        private final Set<SpringLifetime> children = new LinkedHashSet<>();
        private final Object stateLock = new Object();
        private volatile boolean closed;

        private SpringLifetime(SpringObjectContainer container, @Nullable SpringLifetime parent, String scope) {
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
            Object root = findUniqueAssignableByKey(container.rootInstances, type, container.lock);
            if (root != null) {
                return type.cast(root);
            }
            try (Scope ignored = enter()) {
                return container.context.getBean(type);
            } catch (NoUniqueBeanDefinitionException e) {
                throw new IllegalStateException("Multiple Spring beans match " + type.getName(), e);
            } catch (NoSuchBeanDefinitionException e) {
                throw new NoSuchElementException("No Spring bean available for " + type.getName(), e);
            } catch (BeansException e) {
                NoSuchElementException missing = findCause(e, NoSuchElementException.class);
                if (missing != null) {
                    throw missing;
                }
                if (e.getCause() instanceof RuntimeException runtime) {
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
            Object root = findUniqueAssignableByKey(container.rootInstances, type, container.lock);
            if (root != null) {
                return Optional.of(type.cast(root));
            }
            return container.findSingleton(type);
        }

        @Override
        @SuppressWarnings("try") // enter() binds ACTIVE_LIFETIME for the try-with-resources scope
        public Optional<Object> findInstance(String name) {
            Objects.requireNonNull(name, "name");
            requireOpen();
            if (!container.context.containsBean(name)) {
                return Optional.empty();
            }
            try (Scope ignored = enter()) {
                return Optional.of(container.context.getBean(name));
            } catch (NoSuchBeanDefinitionException e) {
                return Optional.empty();
            } catch (BeansException e) {
                NoSuchElementException missing = findCause(e, NoSuchElementException.class);
                if (missing != null) {
                    throw missing;
                }
                if (e.getCause() instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw e;
            }
        }

        @Override
        public Scope enter() {
            requireOpen();
            SpringLifetime previous = ACTIVE_LIFETIME.get();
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
            }
            container.ensureResolvableDependency(type);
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
                SpringLifetime child = new SpringLifetime(container, this, valid);
                children.add(child);
                return child;
            }
        }

        @Override
        public void close() {
            List<SpringLifetime> openChildren;
            List<String> order;
            Map<String, Runnable> callbacks;
            Map<String, Object> beansSnapshot;
            List<AutoCloseable> owned;
            synchronized (stateLock) {
                if (closed) {
                    return;
                }
                closed = true;
                openChildren = new ArrayList<>(children);
                order = new ArrayList<>(creationOrder);
                callbacks = new LinkedHashMap<>(destructionCallbacks);
                beansSnapshot = new LinkedHashMap<>(scopedBeans);
                owned = new ArrayList<>(ownedResources);
                ownedResources.clear();
                children.clear();
                addedInstances.clear();
                scopedBeans.clear();
                creationOrder.clear();
                destructionCallbacks.clear();
                beanLocks.clear();
            }
            if (parent != null) {
                parent.removeChild(this);
            } else {
                container.closeRoot();
            }
            Throwable first = null;
            for (SpringLifetime child : openChildren) {
                try {
                    child.close();
                } catch (Throwable e) {
                    first = recordFailure(first, e);
                }
            }
            Collections.reverse(order);
            for (String beanName : order) {
                Runnable callback = callbacks.get(beanName);
                if (callback != null) {
                    try {
                        callback.run();
                    } catch (Throwable e) {
                        first = recordFailure(first, e);
                    }
                } else if (beansSnapshot.get(beanName) instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Throwable e) {
                        first = recordFailure(first, e);
                    }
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
                    container.context.close();
                } catch (Throwable e) {
                    first = recordFailure(first, e);
                }
            }
            rethrowIfFailed(first);
        }

        private void removeChild(SpringLifetime child) {
            synchronized (stateLock) {
                children.remove(child);
            }
        }

        private SpringLifetime resolveTarget(@Nullable String targetScope) {
            if (targetScope == null) {
                return this;
            }
            for (SpringLifetime current = this; current != null; current = current.parent) {
                if (current.scope.equals(targetScope)) {
                    return current;
                }
            }
            throw new IllegalStateException(
                    "Scope '" + targetScope + "' is not active in lifetime '" + scope + "'");
        }

        private Object getOrCreateBean(String name, ObjectFactory<?> objectFactory) {
            requireOpen();
            Object existing = scopedBeans.get(name);
            if (existing != null) {
                return existing;
            }
            Object beanLock = beanLocks.computeIfAbsent(name, ignored -> new Object());
            synchronized (beanLock) {
                requireOpen();
                Object again = scopedBeans.get(name);
                if (again != null) {
                    return again;
                }
                Object created = objectFactory.getObject();
                synchronized (stateLock) {
                    if (closed) {
                        IllegalStateException closedEx = new IllegalStateException(
                                "Lifetime for scope '" + scope + "' is already closed");
                        Runnable callback = destructionCallbacks.remove(name);
                        if (callback != null) {
                            try {
                                callback.run();
                            } catch (VirtualMachineError e) {
                                throw e;
                            } catch (Throwable closing) {
                                closedEx.addSuppressed(closing);
                            }
                        } else if (created instanceof AutoCloseable closeable) {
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
                    scopedBeans.put(name, created);
                    creationOrder.add(name);
                    return created;
                }
            }
        }

        private @Nullable Object removeBean(String name) {
            synchronized (stateLock) {
                destructionCallbacks.remove(name);
                creationOrder.remove(name);
                return scopedBeans.remove(name);
            }
        }

        private void registerDestruction(String name, Runnable callback) {
            synchronized (stateLock) {
                destructionCallbacks.put(name, callback);
            }
        }

        private @Nullable Object findAdded(Class<?> type) {
            for (SpringLifetime current = this; current != null; current = current.parent) {
                Object match = findUniqueAssignableByKey(current.addedInstances, type, current.stateLock);
                if (match != null) {
                    return match;
                }
            }
            return null;
        }

        private @Nullable Object findScoped(Class<?> type) {
            for (SpringLifetime current = this; current != null; current = current.parent) {
                Object match = findUniqueAssignableValue(current.scopedBeans, type, current.stateLock);
                if (match != null) {
                    return match;
                }
            }
            return null;
        }

        @SuppressWarnings("SynchronizationOnLocalVariableOrMethodParameter") // guard is caller's shared state lock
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

        // exact bean instance identity when checking ambiguity; guard is caller's shared state lock
        @SuppressWarnings({"ReferenceEquality", "SynchronizationOnLocalVariableOrMethodParameter"})
        private static @Nullable Object findUniqueAssignableValue(Map<?, Object> map, Class<?> wanted, Object guard) {
            Object found = null;
            synchronized (guard) {
                for (Object value : map.values()) {
                    if (wanted.isInstance(value)) {
                        if (found != null && found != value) {
                            throw new IllegalStateException("Multiple instances match " + wanted.getName());
                        }
                        found = value;
                    }
                }
            }
            return found;
        }

        private static <T extends Throwable> @Nullable T findCause(Throwable root, Class<T> type) {
            for (Throwable current = root; current != null; current = current.getCause()) {
                if (type.isInstance(current)) {
                    return type.cast(current);
                }
            }
            return null;
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime for scope '" + scope + "' is already closed");
            }
        }

        @SuppressWarnings("ReferenceEquality") // addSuppressed rejects the exact same throwable instance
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
