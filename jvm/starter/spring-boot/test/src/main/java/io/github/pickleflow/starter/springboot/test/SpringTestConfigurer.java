package io.github.pickleflow.starter.springboot.test;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.spring.SpringConfiguration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Scope;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestContextManager;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * {@link Configurer} backed by Spring's {@link TestContextManager}, enabling declarative Spring Boot Test annotations
 * ({@code @SpringBootTest}, {@code @WebMvcTest}, {@code @DataJpaTest}, {@code @ActiveProfiles},
 * {@code @TestPropertySource}, {@code @DirtiesContext}, etc.) on PickleFlow scopes via {@code @ConfiguredBy} or
 * programmatic configuration.
 *
 * <p>Each scope invocation creates its own {@link TestContextManager} instance (safe for parallel scenarios) while
 * sharing Spring's thread-safe context cache underneath; the contexts it used close when the run ends, or on
 * {@link #clearCache()}. Custom PickleFlow scopes ({@code @RunScoped},
 * {@code @FeatureScoped}, {@code @RuleScoped}, {@code @ScenarioScoped}) are registered idempotently on the backing
 * {@link ConfigurableListableBeanFactory}, and plain unannotated glue classes are made per lifetime with the life
 * of a Spring bean, without registering them in the shared cached bean factory: constructor, field and setter
 * injection, {@code @Value}, the {@code Aware} callbacks, the bean post processors, and {@code @PreDestroy} or
 * {@code DisposableBean} when the lifetime closes. A glue dependency the context lacks comes from the lifetime: another
 * glue object of it, or what the run handed it.</p>
 *
 * <p>Each configured scope runs as a Spring test: Spring's test execution listeners see the test class start, the
 * scope's glue object of {@code testClass} prepared as the test instance, and a test method begin and execute before
 * the scope runs, and the same in reverse, with the scope's failure, when it ends. Glue of the scope asking for
 * {@code testClass} gets that object, its fields filled by Spring as a test's are, bean overrides such as
 * {@code @MockitoBean} included; other glue declaring a bean override fails, as Spring would leave it empty. The test
 * method is a stand-in without annotations, so what applies is what {@code testClass} declares; a test class that
 * cannot be instantiated gets the test class callbacks alone. {@link SpringScenarios} makes one with the class it is
 * on.
 * Spring's own {@code @DirtiesContext} listeners are left out, as this configurer dirties a context only once no scope
 * uses it.</p>
 *
 * <p>{@link Configuration} resolves from the scoped Spring {@link Environment} first, falling back to the runner's
 * {@link Configuration} for keys not defined in Spring.</p>
 *
 * <p>When {@link DirtiesContext} is present on {@code testClass} (or dirtying is requested explicitly), context
 * invalidation is coordinated via reference-counted leases so concurrent in-flight scopes never observe a closed
 * context, and actual context teardown runs outside the global lease lock so unrelated contexts are not stalled.</p>
 */
public final class SpringTestConfigurer implements ContextConfigurer {

    /** Hands the cache's release to a run: the contexts it keeps for later scopes close when the run ends. */
    private static final AutoCloseable RELEASE_AT_RUN_END = SpringTestConfigurer::clearCache;
    private static final Object CONTEXT_LOCK = new Object();
    /** The bean overrides Spring reads from a test class alone. */
    private static final Set<String> BEAN_OVERRIDES = Set.of(
            "org.springframework.test.context.bean.override.mockito.MockitoBean",
            "org.springframework.test.context.bean.override.mockito.MockitoSpyBean",
            "org.springframework.test.context.bean.override.convention.TestBean",
            "org.springframework.boot.test.mock.mockito.MockBean",
            "org.springframework.boot.test.mock.mockito.SpyBean");
    /** Cached bean-override lookup per glue class: {@code @Annotation:fieldName}, or empty when none is declared. */
    private static final ClassValue<String> BEAN_OVERRIDE_DECLARED = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> glueType) {
            for (Class<?> current = glueType; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Field field : current.getDeclaredFields()) {
                    for (Annotation annotation : field.getAnnotations()) {
                        if (BEAN_OVERRIDES.contains(annotation.annotationType().getName())) {
                            return "@" + annotation.annotationType().getSimpleName() + " on "
                                    + glueType.getName() + "." + field.getName();
                        }
                    }
                }
            }
            return "";
        }
    };
    // Spring Boot's bootstrapper records the configuration it finds in AOT test attributes the JVM shares, which
    // refuse a second write: two managers of one class built at once would both write
    private static final Object BOOTSTRAP_LOCK = new Object();
    private static final IdentityHashMap<ConfigurableApplicationContext, ContextLease> ACTIVE_LEASES =
            new IdentityHashMap<>();
    private static final IdentityHashMap<ConfigurableApplicationContext, TestContextManager> TRACKED_CONTEXTS =
            new IdentityHashMap<>();
    private static final Set<ConfigurableApplicationContext> SEEN_CONTEXTS =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private final Class<?> testClass;
    private final boolean dirtyBefore;
    private final boolean dirtyAfter;
    private final DirtiesContext.HierarchyMode hierarchyMode;

    private SpringTestConfigurer(Class<?> testClass, boolean dirtyBefore, boolean dirtyAfter,
                                 DirtiesContext.HierarchyMode hierarchyMode) {
        this.testClass = validateTestClass(testClass);
        this.dirtyBefore = dirtyBefore;
        this.dirtyAfter = dirtyAfter;
        this.hierarchyMode = Objects.requireNonNull(hierarchyMode, "hierarchyMode");
    }

    /**
     * Creates a configurer delegating to Spring's {@link TestContextManager} for {@code testClass}, automatically
     * honoring any {@link DirtiesContext} annotation on {@code testClass}.
     *
     * @param testClass class carrying Spring test annotations (for example {@code @SpringBootTest} or
     *                  {@code @WebMvcTest})
     * @return new Spring test configurer
     */
    public static SpringTestConfigurer of(Class<?> testClass) {
        return new SpringTestConfigurer(testClass);
    }

    /**
     * Creates a configurer delegating to Spring's {@link TestContextManager} for {@code testClass}, honoring any
     * {@link DirtiesContext} annotation on it, as {@link #of(Class)} does: the constructor a glue dialect binds a
     * class with, such as the Cucumber one binding a {@code @CucumberContextConfiguration} class.
     *
     * @param testClass class carrying Spring test annotations (for example {@code @SpringBootTest} or
     *                  {@code @WebMvcTest})
     */
    public SpringTestConfigurer(Class<?> testClass) {
        this(testClass, dirtiesBefore(testClass), dirtiesAfter(testClass), hierarchyMode(testClass));
    }

    private static @Nullable DirtiesContext dirties(Class<?> testClass) {
        return AnnotatedElementUtils.findMergedAnnotation(
                Objects.requireNonNull(testClass, "testClass"), DirtiesContext.class);
    }

    private static boolean dirtiesBefore(Class<?> testClass) {
        DirtiesContext dirties = dirties(testClass);
        return dirties != null && (dirties.classMode() == DirtiesContext.ClassMode.BEFORE_CLASS
                || dirties.methodMode() == DirtiesContext.MethodMode.BEFORE_METHOD);
    }

    private static boolean dirtiesAfter(Class<?> testClass) {
        DirtiesContext dirties = dirties(testClass);
        return dirties != null && (dirties.classMode() == DirtiesContext.ClassMode.AFTER_CLASS
                || dirties.methodMode() == DirtiesContext.MethodMode.AFTER_METHOD);
    }

    private static DirtiesContext.HierarchyMode hierarchyMode(Class<?> testClass) {
        DirtiesContext dirties = dirties(testClass);
        return dirties != null ? dirties.hierarchyMode() : DirtiesContext.HierarchyMode.EXHAUSTIVE;
    }

    /**
     * Creates a configurer delegating to Spring's {@link TestContextManager} for {@code testClass} with explicit
     * context-dirtying flags.
     *
     * @param testClass   class carrying Spring test annotations
     * @param dirtyBefore whether to evict and reload any cached context before entering the scope
     * @param dirtyAfter  whether to mark the context dirty and evict it once all active scopes exit
     * @return new Spring test configurer
     */
    public static SpringTestConfigurer of(Class<?> testClass, boolean dirtyBefore, boolean dirtyAfter) {
        return new SpringTestConfigurer(testClass, dirtyBefore, dirtyAfter, hierarchyMode(testClass));
    }

    /**
     * Marks all tracked idle Spring contexts dirty (closing and evicting them from Spring's context cache). Active
     * contexts are marked dirty so they close automatically once their last active scope exits.
     */
    public static void clearCache() {
        List<Map.Entry<ConfigurableApplicationContext, TestContextManager>> closeNow = new ArrayList<>();
        synchronized (CONTEXT_LOCK) {
            for (Map.Entry<ConfigurableApplicationContext, TestContextManager> entry : TRACKED_CONTEXTS.entrySet()) {
                ConfigurableApplicationContext ctx = entry.getKey();
                ContextLease lease = ACTIVE_LEASES.get(ctx);
                if (lease != null) {
                    lease.dirtyOnIdle = true;
                    lease.dirtyManager = entry.getValue();
                } else {
                    ContextLease closingLease = new ContextLease(ctx, DirtiesContext.HierarchyMode.EXHAUSTIVE);
                    closingLease.closing = true;
                    ACTIVE_LEASES.put(ctx, closingLease);
                    closeNow.add(Map.entry(ctx, entry.getValue()));
                }
            }
            for (Map.Entry<ConfigurableApplicationContext, TestContextManager> entry : closeNow) {
                TRACKED_CONTEXTS.remove(entry.getKey());
            }
        }
        Throwable first = null;
        for (Map.Entry<ConfigurableApplicationContext, TestContextManager> entry : closeNow) {
            ConfigurableApplicationContext ctx = entry.getKey();
            try {
                if (ctx.isActive()) {
                    entry.getValue().getTestContext().markApplicationContextDirty(
                            DirtiesContext.HierarchyMode.EXHAUSTIVE);
                }
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            } finally {
                synchronized (CONTEXT_LOCK) {
                    SEEN_CONTEXTS.remove(ctx);
                    ACTIVE_LEASES.remove(ctx);
                    CONTEXT_LOCK.notifyAll();
                }
            }
        }
        ScopedLifetimeSupport.rethrowIfFailed(first, "Failed clearing Spring test context cache");
    }

    /**
     * Returns the Spring test configuration class managed by this configurer.
     *
     * @return test class
     */
    public Class<?> testClass() {
        return testClass;
    }

    @Override
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        // the contexts kept for later scopes of the run close when it ends; handed once per run however often
        scope.onRunEnd(RELEASE_AT_RUN_END);
        Lifetime original = scope.lifetime();
        String scopeName = ScopedLifetimeSupport.resolveScopeName(scope.node().descriptor().scope());

        TestContextManager manager;
        synchronized (BOOTSTRAP_LOCK) {
            manager = new TestContextManager(testClass);
        }
        ConfigurableApplicationContext context;
        ContextLease lease;
        SpringObjectContainer container;
        synchronized (CONTEXT_LOCK) {
            context = acquireContext(manager, original);
            SEEN_CONTEXTS.add(context);
            TRACKED_CONTEXTS.putIfAbsent(context, manager);
            // Registers the scopes on first use; built under the lock, as other scopes share the context
            container = new SpringObjectContainer(context, false);
            lease = ACTIVE_LEASES.computeIfAbsent(context, ctx -> new ContextLease(ctx, hierarchyMode));
            lease.activeCount++;
            if (dirtyAfter) {
                lease.dirtyOnIdle = true;
                lease.dirtyManager = manager;
            }
        }

        Lifetime springDelegate = null;
        SpringTestLifetime scoped = null;
        try {
            Lifetime rootFallback = unwrapRootFallback(original);
            Configuration scopedConfig = buildScopedConfiguration(context, rootFallback);
            springDelegate = container.open(scopeName);
            scoped = new SpringTestLifetime(
                    context, scopedConfig, springDelegate, rootFallback, original, null, testClass, scopeName,
                    manager, lease);
            scope.runIn(scoped);
            scoped.startTest(scope);
        } catch (RuntimeException | Error e) {
            try {
                if (scoped != null) {
                    // releases the lease once: closing it again, as the original lifetime may, does nothing
                    scoped.close();
                } else {
                    if (springDelegate != null) {
                        springDelegate.close();
                    }
                    releaseLease(lease, manager);
                }
            } catch (RuntimeException | Error closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    private static Configuration buildScopedConfiguration(ConfigurableApplicationContext context,
                                                          Lifetime rootFallback) {
        Configuration springConfig = SpringConfiguration.of(context.getEnvironment());
        Optional<Configuration> runnerConfig = rootFallback.findInstance(Configuration.class);
        return runnerConfig
                .map(fallback -> ScopedLifetimeSupport.layeredConfiguration(springConfig, fallback))
                .orElse(springConfig);
    }

    private static Lifetime unwrapRootFallback(Lifetime original) {
        if (original instanceof SpringTestLifetime springParent) {
            return springParent.rootFallback;
        }
        return original;
    }

    private ConfigurableApplicationContext acquireContext(TestContextManager manager, Lifetime original) {
        ConfigurableApplicationContext candidate =
                requireConfigurable(manager.getTestContext().getApplicationContext());
        while (true) {
            ContextLease existingLease = ACTIVE_LEASES.get(candidate);
            if (existingLease != null && existingLease.closing) {
                try {
                    CONTEXT_LOCK.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted waiting for closing Spring context", e);
                }
                candidate = requireConfigurable(manager.getTestContext().getApplicationContext());
                continue;
            }
            if (dirtyBefore && SEEN_CONTEXTS.contains(candidate)) {
                if (original instanceof SpringTestLifetime ancestor && ancestor.holdsContext(candidate)) {
                    if (existingLease != null) {
                        existingLease.dirtyOnIdle = true;
                        existingLease.dirtyManager = manager;
                    }
                    throw new IllegalStateException(
                            "Cannot dirty Spring ApplicationContext before nested scope because an enclosing scope "
                                    + "is actively using it for " + testClass.getName());
                }
                if (existingLease != null && existingLease.activeCount > 0) {
                    try {
                        CONTEXT_LOCK.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(
                                "Interrupted waiting for active Spring context scopes to drain", e);
                    }
                    candidate = requireConfigurable(manager.getTestContext().getApplicationContext());
                    continue;
                }
                manager.getTestContext().markApplicationContextDirty(hierarchyMode);
                SEEN_CONTEXTS.remove(candidate);
                TRACKED_CONTEXTS.remove(candidate);
                candidate = requireConfigurable(manager.getTestContext().getApplicationContext());
                continue;
            }
            return candidate;
        }
    }

    private static void releaseLease(ContextLease lease, TestContextManager manager) {
        TestContextManager dirtyMgr;
        synchronized (CONTEXT_LOCK) {
            lease.activeCount--;
            if (lease.activeCount == 0) {
                if (lease.dirtyOnIdle && lease.context.isActive()) {
                    lease.closing = true;
                    dirtyMgr = lease.dirtyManager != null ? lease.dirtyManager : manager;
                } else {
                    ACTIVE_LEASES.remove(lease.context);
                    CONTEXT_LOCK.notifyAll();
                    return;
                }
            } else {
                return;
            }
        }
        try {
            dirtyMgr.getTestContext().markApplicationContextDirty(lease.hierarchyMode);
        } finally {
            synchronized (CONTEXT_LOCK) {
                SEEN_CONTEXTS.remove(lease.context);
                TRACKED_CONTEXTS.remove(lease.context);
                ACTIVE_LEASES.remove(lease.context);
                CONTEXT_LOCK.notifyAll();
            }
        }
    }

    private static ConfigurableApplicationContext requireConfigurable(ApplicationContext context) {
        if (context instanceof ConfigurableApplicationContext configurable) {
            return configurable;
        }
        throw new IllegalStateException(
                "Spring ApplicationContext is not a ConfigurableApplicationContext: " + context.getClass().getName());
    }

    private static Class<?> validateTestClass(Class<?> testClass) {
        Objects.requireNonNull(testClass, "testClass");
        if (testClass.isPrimitive() || testClass.isArray() || testClass.isEnum() || testClass.isAnnotation()) {
            throw new IllegalArgumentException(
                    "Spring test class must be a class or interface annotated with Spring test configuration: "
                            + testClass.getName());
        }
        return testClass;
    }

    private static boolean looksLikeSpringBean(Class<?> type) {
        // a constructor's @Value is no sign: glue takes one, as a bean does
        return AnnotatedElementUtils.hasAnnotation(type, Component.class)
                || AnnotatedElementUtils.hasAnnotation(type, Scope.class)
                || type.isAnnotationPresent(Singleton.class);
    }

    /** Reference-counted lease coordinating deferred context dirtying across parallel scopes. */
    private static final class ContextLease {
        private final ConfigurableApplicationContext context;
        private final DirtiesContext.HierarchyMode hierarchyMode;
        private int activeCount;
        private boolean dirtyOnIdle;
        private boolean closing;
        private @Nullable TestContextManager dirtyManager;

        private ContextLease(ConfigurableApplicationContext context, DirtiesContext.HierarchyMode hierarchyMode) {
            this.context = context;
            this.hierarchyMode = hierarchyMode;
        }
    }

    /**
     * Thread-safe hierarchical {@link Lifetime} delegating bean lookup to a Spring {@link TestContextManager}
     * context, exposing a layered {@link Configuration}, and falling back to the root PickleFlow lifetime for
     * non-Spring runner objects.
     */
    private static final class SpringTestLifetime implements Lifetime {

        /** The lifetime the current thread entered last, which its glue's event listeners hear events for. */
        private static final ThreadLocal<@Nullable SpringTestLifetime> ENTERED = new ThreadLocal<>();

        /** The event listeners of each glue object, by identity. */
        private final IdentityHashMap<Object, List<ApplicationListener<?>>> glueListeners = new IdentityHashMap<>();

        private final ConfigurableApplicationContext context;
        private final Configuration configuration;
        private final Lifetime springDelegate;
        private final Lifetime rootFallback;
        private final @Nullable Lifetime enclosingAddedSource;
        private final @Nullable SpringTestLifetime enclosing;
        private final Class<?> testClass;
        private final String scope;
        private final @Nullable TestContextManager manager;
        private final @Nullable ContextLease lease;
        private final Map<Class<?>, Object> addedInstances = new LinkedHashMap<>();
        private final Map<Class<?>, Object> dynamicInstances = new LinkedHashMap<>();
        private final List<Object> dynamicCloseables = new ArrayList<>();
        private final List<AutoCloseable> ownedResources = new ArrayList<>();
        private final Set<SpringTestLifetime> children = new LinkedHashSet<>();
        private final Object stateLock = new Object();
        private volatile boolean hasAdded;
        private volatile boolean hasDynamic;
        private volatile boolean closed;
        /** Gives this lifetime's glue the life of a Spring bean, made on first use. */
        private @Nullable GlueBeanFactory glueBeans;
        /** The Spring test this lifetime runs, when it is the one a configurer opened. */
        private @Nullable SpringTest test;

        private SpringTestLifetime(ConfigurableApplicationContext context,
                                   Configuration configuration,
                                   Lifetime springDelegate,
                                   Lifetime rootFallback,
                                   @Nullable Lifetime enclosingAddedSource,
                                   @Nullable SpringTestLifetime enclosing,
                                   Class<?> testClass,
                                   String scope,
                                   @Nullable TestContextManager manager,
                                   @Nullable ContextLease lease) {
            this.context = context;
            this.configuration = configuration;
            this.springDelegate = springDelegate;
            this.rootFallback = rootFallback;
            this.enclosingAddedSource = enclosingAddedSource;
            this.enclosing = enclosing;
            this.testClass = testClass;
            this.scope = scope;
            this.manager = manager;
            this.lease = lease;
        }

        @SuppressWarnings("ReferenceEquality") // exact ApplicationContext instance identity
        private boolean holdsContext(ConfigurableApplicationContext target) {
            for (SpringTestLifetime current = this; current != null; current = current.enclosing) {
                if (current.context == target) {
                    return true;
                }
            }
            return false;
        }

        @Override
        @SuppressWarnings("try")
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
            Object builtin = findBuiltinObject(type);
            if (builtin != null) {
                return type.cast(builtin);
            }
            try (Lifetime.Scope ignored = enter()) {
                return springDelegate.getInstance(type);
            } catch (NoSuchElementException missingInSpring) {
                if (looksLikeSpringBean(type)) {
                    throw new NoSuchElementException(
                            "Class looks like a Spring bean but is not registered in the active context for "
                                    + testClass.getName()
                                    + " (check @Import, test slice exclusions, or component scan): "
                                    + type.getName(), missingInSpring);
                }
                Optional<T> fromFallback = rootFallback.findInstance(type);
                if (fromFallback.isPresent()) {
                    return fromFallback.get();
                }
                if (ScopedLifetimeSupport.isInstantiableGlueClass(
                        type, SpringTestConfigurer::looksLikeSpringBean, "org.springframework.")) {
                    return type.cast(getOrCreateDynamic(type));
                }
                throw missingInSpring;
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
            Object builtin = findBuiltinObject(type);
            if (builtin != null) {
                return Optional.of(type.cast(builtin));
            }
            Optional<T> fromSpring = springDelegate.findInstance(type);
            if (fromSpring.isPresent()) {
                return fromSpring;
            }
            if (looksLikeSpringBean(type)) {
                return Optional.empty();
            }
            return rootFallback.findInstance(type);
        }

        @Override
        public Lifetime.Scope enter() {
            requireOpen();
            // the test context's lifetime innermost: its scoped beans live in it, even where the run's lifetime is a
            // Spring one too, sharing what is active on the thread
            Lifetime.Scope fallbackScope = rootFallback.enter();
            Lifetime.Scope springScope = springDelegate.enter();
            SpringTestLifetime previous = ENTERED.get();
            ENTERED.set(this);
            return new Lifetime.Scope() {
                private boolean exited;

                @Override
                public void close() {
                    if (exited) {
                        return;
                    }
                    exited = true;
                    if (previous == null) {
                        ENTERED.remove();
                    } else {
                        ENTERED.set(previous);
                    }
                    // the reverse of entering: each restores what was active before it
                    try {
                        springScope.close();
                    } finally {
                        fallbackScope.close();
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
            Objects.requireNonNull(childScope, "childScope");
            synchronized (stateLock) {
                requireOpen();
                Lifetime childSpring = springDelegate.open(childScope);
                SpringTestLifetime child = new SpringTestLifetime(
                        context, configuration, childSpring, rootFallback, enclosingAddedSource, this, testClass,
                        childScope, null, null);
                children.add(child);
                return child;
            }
        }

        @Override
        public void close() {
            List<SpringTestLifetime> openChildren;
            List<Object> dynamicSnapshot;
            List<AutoCloseable> owned;
            SpringTest running;
            synchronized (stateLock) {
                if (closed) {
                    return;
                }
                running = test;
                test = null;
                closed = true;
                openChildren = new ArrayList<>(children);
                dynamicSnapshot = new ArrayList<>(dynamicCloseables);
                owned = new ArrayList<>(ownedResources);
                children.clear();
                addedInstances.clear();
                dynamicInstances.clear();
                dynamicCloseables.clear();
                ownedResources.clear();
            }
            if (enclosing != null) {
                enclosing.removeChild(this);
            }
            Throwable first = null;
            for (SpringTestLifetime child : openChildren) {
                try {
                    child.close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            if (running != null) {
                first = running.finish(first);
            }
            Collections.reverse(dynamicSnapshot);
            for (Object instance : dynamicSnapshot) {
                try {
                    destroyDynamic(instance);
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            try {
                springDelegate.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
            Collections.reverse(owned);
            for (AutoCloseable resource : owned) {
                try {
                    resource.close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            if (lease != null && manager != null) {
                try {
                    releaseLease(lease, manager);
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing Spring test lifetime");
        }

        private void removeChild(SpringTestLifetime child) {
            synchronized (stateLock) {
                children.remove(child);
            }
        }

        private void destroyDynamic(Object instance) throws Exception {
            List<ApplicationListener<?>> listeners;
            synchronized (stateLock) {
                listeners = glueListeners.remove(instance);
            }
            if (listeners != null) {
                GlueEventListeners.remove(context, listeners);
            }
            glueBeans().destroy(instance);
        }

        /** Lets {@code glue} hear, through its {@code @EventListener} methods, the events of its scope. */
        private void listen(Object glue) {
            List<ApplicationListener<?>> listeners = GlueEventListeners.add(context, glue, this::runsOnThread);
            if (!listeners.isEmpty()) {
                synchronized (stateLock) {
                    glueListeners.put(glue, listeners);
                }
            }
        }

        /** Whether the current thread runs this lifetime, or one it encloses. */
        private boolean runsOnThread() {
            for (SpringTestLifetime entered = ENTERED.get(); entered != null; entered = entered.enclosing) {
                if (entered == this) {
                    return true;
                }
            }
            return false;
        }

        private GlueBeanFactory glueBeans() {
            synchronized (stateLock) {
                if (glueBeans == null) {
                    glueBeans = new GlueBeanFactory(context.getBeanFactory(), this::fromLifetime);
                }
                return glueBeans;
            }
        }

        /**
         * What a glue constructor's parameter takes: a parameter declaring something, a qualifier or a {@code @Value},
         * or of a generic type, such as an {@code ObjectProvider} or a {@code List} of beans, as Spring resolves it
         * for a bean's constructor; any other, by its type, as {@link #getInstance} gives it.
         */
        private Object constructorArgument(Parameter parameter) {
            if (parameter.getAnnotations().length == 0 && !(parameter.getParameterizedType() instanceof ParameterizedType)) {
                return getInstance(parameter.getType());
            }
            Object resolved;
            try {
                resolved = glueBeans().resolveParameter(parameter);
            } catch (BeansException e) {
                throw (NoSuchElementException) new NoSuchElementException(e.getMessage()).initCause(e);
            }
            if (resolved == null) {
                throw new NoSuchElementException("No Spring bean available for " + parameter);
            }
            return resolved;
        }

        /** What this lifetime gives of {@code type} for a glue dependency the shared context lacks, or nothing. */
        private @Nullable Object fromLifetime(Class<?> type) {
            try {
                return getInstance(type);
            } catch (NoSuchElementException missing) {
                return null;
            }
        }

        /**
         * Runs the Spring test of this lifetime's test class: Spring's test execution listeners, which a scope gets as a
         * test method gets them, its after callbacks running when the lifetime closes, with how the scope ended.
         */
        private void startTest(ConfigurationScope configured) {
            TestContextManager current = Objects.requireNonNull(manager, "a configured lifetime has a manager");
            SpringTest started = new SpringTest(current, configured);
            synchronized (stateLock) {
                requireOpen();
                test = started;
            }
            started.start(testClass, this::createTestInstance);
        }

        /**
         * Makes the scope's glue object of the test class, which Spring then prepares as the test instance: its
         * constructor takes what the scope gives, and Spring's listeners fill its fields, its bean overrides included,
         * as they do a test's. Glue of the scope asking for the test class gets this object; it is destroyed with the
         * scope's other glue.
         */
        @SuppressWarnings("try")
        private Object createTestInstance() {
            Object created;
            try (Lifetime.Scope ignored = enter()) {
                created = ScopedLifetimeSupport.instantiateWith(testClass, Autowired.class, this::constructorArgument);
            }
            synchronized (stateLock) {
                requireOpen();
                dynamicInstances.put(testClass, created);
                dynamicCloseables.add(created);
                hasDynamic = true;
            }
            listen(created);
            return created;
        }

        @SuppressWarnings("try")
        private Object getOrCreateDynamic(Class<?> glueType) {
            synchronized (stateLock) {
                requireOpen();
                Object existing = dynamicInstances.get(glueType);
                if (existing != null) {
                    return existing;
                }
            }
            requireNoBeanOverride(glueType);
            Object created;
            try (Lifetime.Scope ignored = enter()) {
                Object constructed =
                        ScopedLifetimeSupport.instantiateWith(glueType, Autowired.class, this::constructorArgument);
                created = glueBeans().initialize(constructed);
            }
            synchronized (stateLock) {
                if (closed) {
                    IllegalStateException closedEx = new IllegalStateException(
                            "Lifetime for scope '" + scope + "' is already closed");
                    try {
                        destroyDynamic(created);
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable closing) {
                        closedEx.addSuppressed(closing);
                    }
                    throw closedEx;
                }
                Object race = dynamicInstances.get(glueType);
                if (race != null) {
                    try {
                        destroyDynamic(created);
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable ignored) {
                        // winner already recorded
                    }
                    return race;
                }
                dynamicInstances.put(glueType, created);
                dynamicCloseables.add(created);
                hasDynamic = true;
            }
            listen(created);
            return created;
        }

        /**
         * Refuses glue declaring a bean override, a {@code @MockitoBean} or {@code @MockitoSpyBean} field, other than
         * the test class: Spring reads overrides from the test class alone, and would leave the field empty.
         */
        private void requireNoBeanOverride(Class<?> glueType) {
            String override = BEAN_OVERRIDE_DECLARED.get(glueType);
            if (!override.isEmpty()) {
                throw new IllegalStateException(override + " has no effect: Spring reads bean overrides from the "
                        + "class describing the scenario's context alone, " + testClass.getName()
                        + "; declare it there and take the bean through " + glueType.getSimpleName()
                        + "'s constructor");
            }
        }

        private @Nullable Object findBuiltinObject(Class<?> type) {
            if (type == Configuration.class) {
                return configuration;
            }
            if (type == ApplicationContext.class || type == ConfigurableApplicationContext.class) {
                return context;
            }
            if (type == Environment.class) {
                return context.getEnvironment();
            }
            return null;
        }

        private @Nullable Object findAdded(Class<?> type) {
            for (SpringTestLifetime current = this; current != null; current = current.enclosing) {
                if (!current.hasAdded) {
                    continue;
                }
                Object match = ScopedLifetimeSupport.findUniqueAssignableByKey(
                        current.addedInstances, type, current.stateLock);
                if (match != null) {
                    return match;
                }
            }
            if (enclosingAddedSource instanceof SpringTestLifetime springAncestor) {
                return springAncestor.findAdded(type);
            }
            return null;
        }

        private @Nullable Object findDynamic(Class<?> type) {
            for (SpringTestLifetime current = this; current != null; current = current.enclosing) {
                if (!current.hasDynamic) {
                    continue;
                }
                Object match = ScopedLifetimeSupport.findUniqueAssignableByKey(
                        current.dynamicInstances, type, current.stateLock);
                if (match != null) {
                    return match;
                }
            }
            return null;
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime for scope '" + scope + "' is already closed");
            }
        }
    }
}
