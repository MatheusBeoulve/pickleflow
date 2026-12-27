package io.github.pickleflow.injection.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Binding;
import com.google.inject.ConfigurationException;
import com.google.inject.CreationException;
import com.google.inject.Guice;
import com.google.inject.ImplementedBy;
import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Module;
import com.google.inject.Provider;
import com.google.inject.ProvidedBy;
import com.google.inject.ProvisionException;
import com.google.inject.ScopeAnnotation;
import com.google.inject.Scopes;
import com.google.inject.spi.Element;
import com.google.inject.spi.Elements;
import com.google.inject.spi.PrivateElements;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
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

/**
 * {@link ObjectContainer} backed by Google Guice 7.
 *
 * <p>Supports PickleFlow's hierarchical scopes ({@code run}, {@code feature}, {@code rule}, {@code scenario}) via
 * {@link RunScoped}, {@link FeatureScoped}, {@link RuleScoped}, and {@link ScenarioScoped}. Unscoped glue classes
 * added through {@link #addClass(Class)} live in the {@link Lifetime} that resolves them, as do the classes their
 * constructors take, and those classes' constructors take in turn, when Guice would build them just in time: the glue
 * of a scenario shares one of each. Any {@link AutoCloseable} instances created within a lifetime are closed in reverse
 * creation order when that lifetime closes.</p>
 */
public final class GuiceObjectContainer implements ObjectContainer {

    /** Known PickleFlow lifetime scope names in hierarchy order. */
    private static final Set<String> KNOWN_SCOPES = Set.of("run", "feature", "rule", "scenario");

    private static final ThreadLocal<@Nullable GuiceLifetime> ACTIVE_LIFETIME = new ThreadLocal<>();

    private final List<Module> userModules;
    private final Set<Class<?>> glueClasses = new LinkedHashSet<>();
    private final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    private final Object lock = new Object();
    private volatile boolean hasRootInstances;
    private volatile @Nullable ResolvedInjector resolved;

    /**
     * Creates a container with no extra Guice modules.
     */
    public GuiceObjectContainer() {
        this(List.of());
    }

    /**
     * Creates a container configured with additional Guice {@link Module}s.
     *
     * @param modules user Guice modules
     */
    public GuiceObjectContainer(List<? extends Module> modules) {
        Objects.requireNonNull(modules, "modules");
        this.userModules = List.copyOf(modules);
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
            hasRootInstances = true;
        }
    }

    @Override
    public Lifetime open(String scope) {
        String validScope = validateScope(scope);
        ResolvedInjector active = ensureInjector();
        return new GuiceLifetime(active, this, null, validScope);
    }

    private ResolvedInjector ensureInjector() {
        ResolvedInjector existing = resolved;
        if (existing != null) {
            return existing;
        }
        synchronized (lock) {
            ResolvedInjector current = resolved;
            if (current == null) {
                List<Element> userElements = userModules.isEmpty() ? List.of() : Elements.getElements(userModules);
                Set<Key<?>> userBoundKeys = collectBoundKeys(userElements);
                try {
                    current = new ResolvedInjector(createInjector(glueClasses, userElements, userBoundKeys), Map.of());
                } catch (CreationException e) {
                    current = withoutBrokenGlue(userElements, userBoundKeys, e);
                }
                resolved = current;
            }
            return current;
        }
    }

    private Injector createInjector(Set<Class<?>> glue, List<Element> userElements, Set<Key<?>> userBoundKeys) {
        List<Module> modules = new ArrayList<>();
        modules.add(new PickleFlowScopeModule(Set.copyOf(glue), Map.copyOf(rootInstances), userBoundKeys));
        if (!userElements.isEmpty()) {
            modules.add(Elements.getModule(userElements));
        }
        return Guice.createInjector(modules);
    }

    /**
     * The injector of the glue classes Guice can bind alone, when it cannot bind them all: a glue class needing what
     * these modules do not bind, such as one a scenario's own injector binds, is left out, and fails where it is looked
     * up, with what Guice said of it. What fails with no glue class at all fails here.
     */
    private ResolvedInjector withoutBrokenGlue(List<Element> userElements, Set<Key<?>> userBoundKeys,
                                               CreationException all) {
        Set<Class<?>> bindable = new LinkedHashSet<>();
        Map<Class<?>, CreationException> broken = new LinkedHashMap<>();
        for (Class<?> glueClass : glueClasses) {
            try {
                createInjector(Set.of(glueClass), userElements, userBoundKeys);
                bindable.add(glueClass);
            } catch (CreationException alone) {
                broken.put(glueClass, alone);
            }
        }
        if (broken.isEmpty()) {
            throw new IllegalArgumentException("Cannot configure Guice injector for glue classes", all);
        }
        try {
            return new ResolvedInjector(createInjector(bindable, userElements, userBoundKeys), Map.copyOf(broken));
        } catch (CreationException e) {
            IllegalArgumentException failed = new IllegalArgumentException(
                    "Cannot configure Guice injector for glue classes", all);
            failed.addSuppressed(e);
            throw failed;
        }
    }

    /**
     * @param injector the injector
     * @param broken   the glue classes it leaves out, with what Guice said of each
     */
    private record ResolvedInjector(Injector injector, Map<Class<?>, CreationException> broken) {}

    private static Set<Key<?>> collectBoundKeys(List<Element> elements) {
        if (elements.isEmpty()) {
            return Set.of();
        }
        Set<Key<?>> keys = new LinkedHashSet<>();
        for (Element element : elements) {
            if (element instanceof Binding<?> binding) {
                keys.add(binding.getKey());
            } else if (element instanceof PrivateElements priv) {
                keys.addAll(priv.getExposedKeys());
            }
        }
        return Set.copyOf(keys);
    }

    private void requireNotOpened() {
        if (resolved != null) {
            throw new IllegalStateException("Cannot modify container after a lifetime has been opened");
        }
    }

    /**
     * The Guice scope keeping an object in the {@link Lifetime} of {@code scope} that is active where it is looked up,
     * as {@link ScenarioScoped} and the other PickleFlow scope annotations do: for a module binding a scope annotation
     * of another library to one of PickleFlow's.
     *
     * @param scope {@code run}, {@code feature}, {@code rule} or {@code scenario}
     * @return the scope
     * @throws IllegalArgumentException if {@code scope} is none of them
     */
    public static com.google.inject.Scope lifetimeScope(String scope) {
        return new LifetimeScope(validateScope(scope));
    }

    private static String validateScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        if (!KNOWN_SCOPES.contains(scope)) {
            throw new IllegalArgumentException("Unknown scope '" + scope + "'");
        }
        return scope;
    }

    private static @Nullable GuiceLifetime currentLifetime() {
        return ACTIVE_LIFETIME.get();
    }

    /** Guice module registering PickleFlow scopes, glue classes, and root instances. */
    private static final class PickleFlowScopeModule extends AbstractModule {

        private final Set<Class<?>> glueClasses;
        private final Map<Class<?>, Object> rootInstances;
        private final Set<Key<?>> userBoundKeys;

        private PickleFlowScopeModule(Set<Class<?>> glueClasses, Map<Class<?>, Object> rootInstances,
                                      Set<Key<?>> userBoundKeys) {
            this.glueClasses = glueClasses;
            this.rootInstances = rootInstances;
            this.userBoundKeys = userBoundKeys;
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        protected void configure() {
            com.google.inject.Scope currentScope = new LifetimeScope(null);
            bindScope(RunScoped.class, new LifetimeScope("run"));
            bindScope(FeatureScoped.class, new LifetimeScope("feature"));
            bindScope(RuleScoped.class, new LifetimeScope("rule"));
            bindScope(ScenarioScoped.class, new LifetimeScope("scenario"));

            for (Map.Entry<Class<?>, Object> entry : rootInstances.entrySet()) {
                bindGiven(entry.getKey(), entry.getValue());
            }

            Set<Class<?>> boundDynamicTypes = new LinkedHashSet<>();
            for (Class<?> glueClass : glueClasses) {
                bindGlue((Class) glueClass, currentScope);
                bindMissingLifetimeDependencies(glueClass, boundDynamicTypes);
            }
            bindSharedDependencies(currentScope);
        }

        /**
         * Binds the classes glue constructors take, and those their constructors take in turn, to the lifetime
         * resolving them, as glue is: the glue of a scenario shares one of each, as under Cucumber's PicoContainer.
         * Only classes Guice would build just in time are bound so: not those a module binds, a scope annotation
         * scopes, or the JDK provides.
         */
        private void bindSharedDependencies(com.google.inject.Scope currentScope) {
            Set<Class<?>> shared = new LinkedHashSet<>();
            ArrayDeque<Class<?>> pending = new ArrayDeque<>(glueClasses);
            while (!pending.isEmpty()) {
                Constructor<?> constructor = targetConstructor(pending.pop());
                if (constructor == null) {
                    continue;
                }
                for (Class<?> paramType : constructor.getParameterTypes()) {
                    if (sharedLikeGlue(paramType) && shared.add(paramType)) {
                        bind(paramType).in(currentScope);
                        pending.add(paramType);
                    }
                }
            }
        }

        private boolean sharedLikeGlue(Class<?> type) {
            // a class Guice builds; an interface, such as a Provider, which has no key of its own raw, is not one
            if (type.isPrimitive() || type.isArray() || type.getClassLoader() == null
                    || !canGuiceConstructImplicitly(type)) {
                return false;
            }
            return !glueClasses.contains(type)
                    && !rootInstances.containsKey(type)
                    && !userBoundKeys.contains(Key.get(type))
                    && !hasScopeAnnotation(type)
                    && !type.isAnnotationPresent(ImplementedBy.class)
                    && !type.isAnnotationPresent(ProvidedBy.class);
        }

        private <T> void bindGlue(Class<T> glueClass, com.google.inject.Scope currentScope) {
            if (userBoundKeys.contains(Key.get(glueClass))) {
                return;
            }
            Constructor<T> constructor = selectConstructor(glueClass);
            boolean hasScope = hasScopeAnnotation(glueClass);
            if (constructor != null) {
                if (hasScope) {
                    bind(glueClass).toConstructor(constructor);
                } else {
                    bind(glueClass).toConstructor(constructor).in(currentScope);
                }
            } else if (!hasScope) {
                bind(glueClass).in(currentScope);
            }
        }

        /**
         * Binds a type the container was given so that what the active lifetime or an enclosing one was given as it
         * comes first, as {@link Lifetime#getInstance} finds it: glue gets the object its lifetime would give.
         */
        private <T> void bindGiven(Class<T> type, Object given) {
            requestInjection(given);
            bind(type).toProvider(() -> {
                @SuppressWarnings("resource") // borrowed from ACTIVE_LIFETIME, owned by caller
                GuiceLifetime active = currentLifetime();
                Object added = active == null ? null : active.findAdded(type);
                return type.cast(added != null ? added : given);
            });
        }

        private void bindMissingLifetimeDependencies(Class<?> glueClass, Set<Class<?>> boundDynamicTypes) {
            Constructor<?> constructor = targetConstructor(glueClass);
            if (constructor == null) {
                return;
            }
            for (Class<?> paramType : constructor.getParameterTypes()) {
                if (shouldBindLifetimeDependency(paramType) && boundDynamicTypes.add(paramType)) {
                    bindDynamicDependency(paramType);
                }
            }
        }

        private <T> void bindDynamicDependency(Class<T> type) {
            bind(type).toProvider(() -> {
                @SuppressWarnings("resource") // borrowed from ACTIVE_LIFETIME, owned by caller
                GuiceLifetime active = currentLifetime();
                if (active == null) {
                    throw new ProvisionException("No active PickleFlow lifetime for " + type.getName());
                }
                Object added = active.findAdded(type);
                if (added != null) {
                    return type.cast(added);
                }
                throw new ProvisionException("No object available for " + type.getName(),
                        new NoSuchElementException("No object available for " + type.getName()));
            });
        }

        private boolean shouldBindLifetimeDependency(Class<?> paramType) {
            if (paramType.isPrimitive()
                    || paramType == Injector.class
                    || paramType == Provider.class
                    || paramType == jakarta.inject.Provider.class
                    || "java.util.logging.Logger".equals(paramType.getName())) {
                return false;
            }
            if (glueClasses.contains(paramType)
                    || rootInstances.containsKey(paramType)
                    || userBoundKeys.contains(Key.get(paramType))) {
                return false;
            }
            return !canGuiceConstructImplicitly(paramType);
        }

        private static boolean canGuiceConstructImplicitly(Class<?> type) {
            if (type.isInterface() || Modifier.isAbstract(type.getModifiers())) {
                return false;
            }
            for (Constructor<?> ctor : type.getDeclaredConstructors()) {
                if (ctor.isAnnotationPresent(Inject.class)
                        || ctor.isAnnotationPresent(jakarta.inject.Inject.class)) {
                    return true;
                }
                if (Modifier.isPublic(ctor.getModifiers()) && ctor.getParameterCount() == 0) {
                    return true;
                }
            }
            return false;
        }

        private static @Nullable Constructor<?> targetConstructor(Class<?> type) {
            Constructor<?>[] declared = type.getDeclaredConstructors();
            for (Constructor<?> candidate : declared) {
                if (candidate.isAnnotationPresent(Inject.class)
                        || candidate.isAnnotationPresent(jakarta.inject.Inject.class)) {
                    return candidate;
                }
            }
            if (declared.length == 1) {
                return declared[0];
            }
            for (Constructor<?> candidate : declared) {
                if (Modifier.isPublic(candidate.getModifiers()) && candidate.getParameterCount() == 0) {
                    return candidate;
                }
            }
            return null;
        }

        private static boolean hasScopeAnnotation(Class<?> type) {
            for (Annotation annotation : type.getAnnotations()) {
                Class<? extends Annotation> annotationType = annotation.annotationType();
                if (annotationType == Singleton.class
                        || annotationType == com.google.inject.Singleton.class
                        || annotationType == RunScoped.class
                        || annotationType == FeatureScoped.class
                        || annotationType == RuleScoped.class
                        || annotationType == ScenarioScoped.class
                        || annotationType.isAnnotationPresent(jakarta.inject.Scope.class)
                        || annotationType.isAnnotationPresent(ScopeAnnotation.class)) {
                    return true;
                }
            }
            return false;
        }

        @SuppressWarnings("unchecked")
        private static <T> @Nullable Constructor<T> selectConstructor(Class<T> type) {
            Constructor<?>[] declared = type.getDeclaredConstructors();
            for (Constructor<?> candidate : declared) {
                if (candidate.isAnnotationPresent(Inject.class)
                        || candidate.isAnnotationPresent(jakarta.inject.Inject.class)) {
                    return null;
                }
            }
            if (declared.length == 1) {
                Constructor<T> sole = (Constructor<T>) declared[0];
                if (!Modifier.isPublic(sole.getModifiers()) || sole.getParameterCount() > 0) {
                    sole.setAccessible(true);
                    return sole;
                }
                return null;
            }
            return null;
        }
    }

    /** Guice {@link com.google.inject.Scope} backed by an active {@link GuiceLifetime} on the current thread. */
    private static final class LifetimeScope implements com.google.inject.Scope {

        private final @Nullable String targetScope;

        private LifetimeScope(@Nullable String targetScope) {
            this.targetScope = targetScope;
        }

        @Override
        public <T> Provider<T> scope(Key<T> key, Provider<T> unscoped) {
            return () -> {
                @SuppressWarnings("resource") // borrowed from ACTIVE_LIFETIME, owned by caller
                GuiceLifetime active = currentLifetime();
                if (active == null) {
                    throw new ProvisionException("No active PickleFlow lifetime for " + key);
                }
                GuiceLifetime target = active.resolveTarget(targetScope);
                return target.getOrCreate(key, unscoped);
            };
        }
    }

    /** Thread-safe hierarchical {@link Lifetime} backed by Guice and disposing {@link AutoCloseable}s on close. */
    private static final class GuiceLifetime implements Lifetime {

        private final ResolvedInjector resolved;
        private final GuiceObjectContainer container;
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

        private GuiceLifetime(ResolvedInjector resolved, GuiceObjectContainer container,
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

        private GuiceLifetime resolveTarget(@Nullable String targetScope) {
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
        private <T> T getOrCreate(Key<T> key, Provider<T> unscoped) {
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

        private @Nullable Object findAdded(Class<?> type) {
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
    }
}
