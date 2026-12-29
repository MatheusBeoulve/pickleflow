package io.github.pickleflow.injection.micronaut;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.micronaut.internal.GlueEvents;
import io.github.pickleflow.injection.micronaut.internal.MicronautContainer;
import io.github.pickleflow.injection.micronaut.internal.MicronautLifetime;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.context.scope.BeanCreationContext;
import io.micronaut.context.scope.CustomScope;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanIdentifier;
import jakarta.inject.Singleton;

import java.lang.annotation.Annotation;
import java.util.Objects;
import java.util.Optional;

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

    private final MicronautContainer container;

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
        this.container = new MicronautContainer(context, closeContextOnRunClose);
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
        container.addClass(glueClass);
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        container.addInstance(type, instance);
    }

    @Override
    public Lifetime open(String scope) {
        return container.open(scope);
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
        MicronautLifetime.listen(lifetime, glue);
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
            MicronautLifetime.dispatch(event);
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
            return GlueEvents.silenceUnscopedGlue(event, context);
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
            return MicronautLifetime.getOrCreate(targetScope, creationContext);
        }

        @Override
        public <T> Optional<T> remove(BeanIdentifier identifier) {
            return MicronautLifetime.remove(targetScope, identifier);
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
