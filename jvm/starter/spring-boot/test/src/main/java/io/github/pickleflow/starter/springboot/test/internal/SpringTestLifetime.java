package io.github.pickleflow.starter.springboot.test.internal;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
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
 * Thread-safe hierarchical {@link Lifetime} delegating bean lookup to a Spring {@link TestContextManager}
 * context, exposing a layered {@link Configuration}, and falling back to the root PickleFlow lifetime for
 * non-Spring runner objects.
 */
public final class SpringTestLifetime implements Lifetime {

    /** The lifetime the current thread entered last, which its glue's event listeners hear events for. */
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
    private final @Nullable AutoCloseable release;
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

    /**
     * The lifetime a configured scope runs in: the test context's beans first, then the runner's lifetime.
     *
     * @param context              the test's application context
     * @param configuration        the configuration the lifetime offers
     * @param springDelegate       the lifetime of a container over {@code context}
     * @param rootFallback         the runner's lifetime, for what Spring does not make
     * @param enclosingAddedSource the lifetime the scope ran in before, whose added instances stay visible
     * @param testClass            the class Spring's test context is for
     * @param scope                the scope's name
     * @param manager              the test context manager of the scope
     * @param release              run once as the lifetime closes, to give the context back
     */
    public SpringTestLifetime(ConfigurableApplicationContext context, Configuration configuration,
                              Lifetime springDelegate, Lifetime rootFallback, Lifetime enclosingAddedSource,
                              Class<?> testClass, String scope, TestContextManager manager, AutoCloseable release) {
        this(context, configuration, springDelegate, rootFallback, enclosingAddedSource, null, testClass, scope, manager,
                release);
    }

    private SpringTestLifetime(ConfigurableApplicationContext context,
                               Configuration configuration,
                               Lifetime springDelegate,
                               Lifetime rootFallback,
                               @Nullable Lifetime enclosingAddedSource,
                               @Nullable SpringTestLifetime enclosing,
                               Class<?> testClass,
                               String scope,
                               @Nullable TestContextManager manager,
                               @Nullable AutoCloseable release) {
        this.context = context;
        this.configuration = configuration;
        this.springDelegate = springDelegate;
        this.rootFallback = rootFallback;
        this.enclosingAddedSource = enclosingAddedSource;
        this.enclosing = enclosing;
        this.testClass = testClass;
        this.scope = scope;
        this.manager = manager;
        this.release = release;
    }

    @SuppressWarnings("ReferenceEquality") // exact ApplicationContext instance identity
    public boolean holdsContext(ConfigurableApplicationContext target) {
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
                    type, SpringTestLifetime::looksLikeSpringBean, "org.springframework.")) {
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
        if (release != null) {
            try {
                release.close();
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
            throw new NoSuchElementException(e.getMessage(), e);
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
    public void startTest(ConfigurationScope configured) {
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

    /** The runner's lifetime {@code lifetime} falls back to, or {@code lifetime} itself when it is not one of these. */
    public static Lifetime rootFallbackOf(Lifetime lifetime) {
        return lifetime instanceof SpringTestLifetime scoped ? scoped.rootFallback : lifetime;
    }

    private static boolean looksLikeSpringBean(Class<?> type) {
        // a constructor's @Value is no sign: glue takes one, as a bean does
        return AnnotatedElementUtils.hasAnnotation(type, Component.class)
                || AnnotatedElementUtils.hasAnnotation(type, org.springframework.context.annotation.Scope.class)
                || type.isAnnotationPresent(Singleton.class);
    }
}
