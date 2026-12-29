package io.github.pickleflow.injection.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.context.scope.BeanCreationContext;
import io.micronaut.context.scope.CreatedBean;
import io.micronaut.context.scope.CustomScope;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanIdentifier;
import io.micronaut.inject.ExecutableMethod;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
    static final ThreadLocal<@Nullable MicronautLifetime> ACTIVE_LIFETIME = new ThreadLocal<>();
    static final ThreadLocal<Set<Class<?>>> CREATING_DYNAMIC = ThreadLocal.withInitial(HashSet::new);

    final ApplicationContext context;
    final boolean closeContextOnRunClose;
    final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    private final Set<Class<?>> dynamicGlueClasses = new LinkedHashSet<>();
    final Object lock = new Object();
    volatile boolean hasRootInstances;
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
    <T> @Nullable BeanDefinition<T> unscopedClassDefinition(Class<T> type) {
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

    <T> Optional<T> findSingleton(Class<T> type) {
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

    @Nullable Class<?> findDynamicGlueClass(Class<?> wanted) {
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

    static String validateScope(String scope) {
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
}
