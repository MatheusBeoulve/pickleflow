package io.github.pickleflow.starter.cdi;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.cdi.CdiObjectContainer;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import jakarta.enterprise.context.spi.CreationalContext;
import jakarta.enterprise.event.ObserverException;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.literal.InjectLiteral;
import jakarta.enterprise.inject.se.SeContainerInitializer;
import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.inject.spi.AnnotatedConstructor;
import jakarta.enterprise.inject.spi.AnnotatedField;
import jakarta.enterprise.inject.spi.AnnotatedParameter;
import jakarta.enterprise.inject.spi.AnnotatedType;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.enterprise.inject.spi.InjectionTarget;
import jakarta.enterprise.inject.spi.InjectionTargetFactory;
import jakarta.enterprise.inject.spi.configurator.AnnotatedConstructorConfigurator;
import jakarta.enterprise.inject.spi.configurator.AnnotatedTypeConfigurator;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Runs each scope it configures in a CDI SE container of its own, made as the {@link CdiScenarios} class it is made
 * with describes, through {@link CdiObjectContainer}: the container starts on the scope's first lookup and stops
 * when the scope ends.
 *
 * <p>A scope's lifetime looks up what the scope was given first, then the container's beans, then what the run
 * gives, and makes the rest once for the scope, as glue: injected by the container, its interceptors and lifecycle
 * callbacks applied, with what no bean satisfies, such as the scope's other glue, taken from the scope. A class whose
 * one constructor has no {@code @Inject} is made by it; one whose constructor takes what no bean satisfies is made by
 * the scope, and then has no interceptors.</p>
 */
public final class CdiScenariosConfigurer implements ContextConfigurer {

    private final Class<?> scenariosClass;
    private final CdiScenarios described;

    /**
     * Creates a configurer giving scopes the container {@code scenariosClass} describes: the constructor
     * {@link CdiScenarios} binds a class with.
     *
     * @param scenariosClass a class annotated with {@link CdiScenarios}
     * @throws IllegalArgumentException when {@code scenariosClass} is not annotated with it
     */
    public CdiScenariosConfigurer(Class<?> scenariosClass) {
        this.scenariosClass = Objects.requireNonNull(scenariosClass, "scenariosClass");
        CdiScenarios annotation = scenariosClass.getAnnotation(CdiScenarios.class);
        if (annotation == null) {
            throw new IllegalArgumentException("CDI scenarios need a class annotated with @CdiScenarios: "
                    + scenariosClass.getName());
        }
        this.described = annotation;
    }

    @Override
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        Lifetime original = scope.lifetime();
        GlueObservers observers = new GlueObservers();
        CdiObjectContainer container = new CdiObjectContainer(() -> initializer(observers));
        original.findInstance(Configuration.class)
                .ifPresent(configuration -> container.addInstance(Configuration.class, configuration));
        Lifetime cdi = container.open(ScopedLifetimeSupport.resolveScopeName(scope.node().descriptor().scope()));
        ScenarioLifetime lifetime = new ScenarioLifetime(cdi, original, null);
        observers.lifetime = lifetime;
        try {
            scope.runIn(lifetime);
        } catch (RuntimeException | Error e) {
            try {
                lifetime.close();
            } catch (RuntimeException | Error closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    /** An initializer making the container {@link CdiScenarios} describes. */
    private SeContainerInitializer initializer(GlueObservers observers) {
        SeContainerInitializer initializer = SeContainerInitializer.newInstance();
        initializer.addExtensions(observers);
        if (!described.discovery()) {
            initializer.disableDiscovery();
        }
        if (described.beanClasses().length > 0) {
            initializer.addBeanClasses(described.beanClasses());
        }
        if (described.packages().length > 0) {
            initializer.addPackages(true, described.packages());
        }
        if (described.extensions().length > 0) {
            initializer.addExtensions(described.extensions());
        }
        if (described.alternatives().length > 0) {
            initializer.selectAlternatives(described.alternatives());
        }
        return initializer;
    }

    @Override
    public String toString() {
        return "CdiScenariosConfigurer[" + scenariosClass.getName() + "]";
    }

    /**
     * Delivers the container's events to the observer methods of the glue objects its scope made: one observer of
     * every event, calling each glue object's {@link Observes} methods whose parameter takes the event and whose
     * qualifiers the event has. A glue object hears the events fired once it is made: what no step of the scope has
     * used yet hears none.
     */
    static final class GlueObservers implements Extension {

        private volatile @Nullable ScenarioLifetime lifetime;

        void afterBeanDiscovery(@Observes AfterBeanDiscovery discovery, BeanManager beans) {
            discovery.addObserverMethod()
                    .beanClass(GlueObservers.class)
                    .observedType(Object.class)
                    .qualifiers(Any.Literal.INSTANCE)
                    .notifyWith(context -> {
                        ScenarioLifetime running = lifetime;
                        if (running != null) {
                            running.deliver(beans, context.getEvent(), context.getMetadata().getQualifiers());
                        }
                    });
        }
    }

    /** A scope's lifetime on a lifetime of its own CDI container, the run's objects after the container's beans. */
    private static final class ScenarioLifetime implements Lifetime {

        private record ObserverMethod(Method method, int observedIndex, Class<?> eventType,
                                      Set<Annotation> observedAnnotations, List<Class<?>> parameterTypes) {}

        /** The {@link Observes} methods of each glue class, its own and inherited. */
        private static final ClassValue<List<ObserverMethod>> OBSERVERS = new ClassValue<>() {
            @Override
            protected List<ObserverMethod> computeValue(Class<?> type) {
                List<ObserverMethod> found = new ArrayList<>();
                for (Class<?> current = type; current != null && current != Object.class;
                     current = current.getSuperclass()) {
                    for (Method method : current.getDeclaredMethods()) {
                        if (Modifier.isStatic(method.getModifiers())) {
                            continue;
                        }
                        Parameter[] parameters = method.getParameters();
                        for (int i = 0; i < parameters.length; i++) {
                            if (parameters[i].isAnnotationPresent(Observes.class)) {
                                method.setAccessible(true);
                                found.add(new ObserverMethod(
                                        method,
                                        i,
                                        parameters[i].getType(),
                                        Set.of(parameters[i].getAnnotations()),
                                        List.of(method.getParameterTypes())));
                                break;
                            }
                        }
                    }
                }
                return List.copyOf(found);
            }
        };

        private final Lifetime cdi;
        private final Lifetime original;
        private final @Nullable ScenarioLifetime enclosing;
        private final Map<Class<?>, Object> added = new LinkedHashMap<>();
        private final Map<Class<?>, Object> glue = new LinkedHashMap<>();
        private final List<AutoCloseable> disposals = new ArrayList<>();
        private final List<ScenarioLifetime> children = new ArrayList<>();
        private final Object stateLock = new Object();
        private volatile boolean hasAdded;
        private volatile boolean hasGlue;
        private volatile boolean closed;

        private ScenarioLifetime(Lifetime cdi, Lifetime original, @Nullable ScenarioLifetime enclosing) {
            this.cdi = cdi;
            this.original = original;
            this.enclosing = enclosing;
        }

        @Override
        @SuppressWarnings("resource") // root() returns an enclosing lifetime owned by the caller
        public <T> T getInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object own = findOwn(type);
            if (own != null) {
                return type.cast(own);
            }
            if (isBean(type)) {
                return cdi.getInstance(type);
            }
            Optional<T> given = original.findInstance(type);
            return given.orElseGet(() -> type.cast(root().glueOf(type)));
        }

        private ScenarioLifetime root() {
            ScenarioLifetime root = this;
            while (root.enclosing != null) {
                root = root.enclosing;
            }
            return root;
        }

        /** Calls the {@link Observes} methods of the scope's glue objects that observe {@code event}. */
        private void deliver(BeanManager beans, Object event, Set<Annotation> qualifiers) {
            if (!hasGlue || closed) {
                return;
            }
            List<Object> made;
            synchronized (stateLock) {
                if (closed || glue.isEmpty()) {
                    return;
                }
                made = List.copyOf(glue.values());
            }
            for (Object object : made) {
                for (ObserverMethod observer : OBSERVERS.get(object.getClass())) {
                    if (!observer.eventType().isInstance(event)
                            || !qualifiersMatch(beans, qualifiers, observer.observedAnnotations())) {
                        continue;
                    }
                    List<Class<?>> parameterTypes = observer.parameterTypes();
                    Object[] arguments = new Object[parameterTypes.size()];
                    for (int i = 0; i < parameterTypes.size(); i++) {
                        arguments[i] = i == observer.observedIndex() ? event : getInstance(parameterTypes.get(i));
                    }
                    try {
                        observer.method().invoke(object, arguments);
                    } catch (InvocationTargetException e) {
                        Throwable cause = e.getCause();
                        if (cause instanceof RuntimeException runtime) {
                            throw runtime;
                        }
                        if (cause instanceof Error error) {
                            throw error;
                        }
                        throw new ObserverException(cause);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException("Cannot call observer " + observer.method(), e);
                    }
                }
            }
        }

        private static boolean qualifiersMatch(BeanManager beans, Set<Annotation> eventQualifiers,
                                               Set<Annotation> observedAnnotations) {
            for (Annotation annotation : observedAnnotations) {
                if (beans.isQualifier(annotation.annotationType()) && !eventQualifiers.contains(annotation)) {
                    return false;
                }
            }
            return true;
        }

        /** The scope's glue object of {@code type}, made now if the scope has none. */
        private Object glueOf(Class<?> type) {
            synchronized (stateLock) {
                requireOpen();
                Object made = glue.get(type);
                if (made != null) {
                    return made;
                }
            }
            if (type.isInterface() || Modifier.isAbstract(type.getModifiers()) || type.isPrimitive()
                    || type.isArray()) {
                throw new NoSuchElementException("No object available for " + type.getName()
                        + ": it is no bean of the CDI container, and cannot be made");
            }
            Object made = makeGlue(type);
            synchronized (stateLock) {
                Object raced = glue.putIfAbsent(type, made);
                if (raced != null) {
                    return raced;
                }
                hasGlue = true;
                return made;
            }
        }

        @SuppressWarnings("try")
        private <T> T makeGlue(Class<T> type) {
            BeanManager beans = cdi.getInstance(BeanManager.class);
            AnnotatedType<T> annotated = beans.createAnnotatedType(type);
            InjectionTargetFactory<T> factory = beans.getInjectionTargetFactory(annotated);
            List<Field> fromScope = new ArrayList<>();
            for (AnnotatedField<? super T> field : annotated.getFields()) {
                if (field.isAnnotationPresent(Inject.class)
                        && !satisfied(beans, field.getBaseType(), field.getAnnotations())) {
                    fromScope.add(field.getJavaMember());
                }
            }
            Made made = made(beans, annotated);
            if (!fromScope.isEmpty() || made != Made.BY_CONTAINER) {
                // the container's view of the class changes only where it must: changing it loses its interceptors
                AnnotatedTypeConfigurator<T> configurator = factory.configure();
                configurator.filterFields(field -> fromScope.contains(field.getJavaMember()))
                        .forEach(field -> field.remove(annotation -> annotation.annotationType() == Inject.class));
                for (AnnotatedConstructorConfigurator<T> constructor : configurator.constructors()) {
                    if (made == Made.BY_SCOPE) {
                        constructor.remove(annotation -> annotation.annotationType() == Inject.class);
                    } else if (made == Made.BY_CONTAINER_MARKED) {
                        constructor.add(InjectLiteral.INSTANCE);
                    }
                }
            }
            InjectionTarget<T> target = factory.createInjectionTarget(null);
            CreationalContext<T> context = beans.createCreationalContext(null);
            T instance;
            try (Lifetime.Scope ignored = enter()) {
                instance = made != Made.BY_SCOPE ? target.produce(context) : type.cast(ScopedLifetimeSupport
                        .instantiateWith(type, Inject.class, parameter -> argument(beans, parameter, context)));
                target.inject(instance, context);
                for (Field field : fromScope) {
                    field.setAccessible(true);
                    field.set(instance, getInstance(field.getType()));
                }
                target.postConstruct(instance);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot inject glue " + type.getName(), e);
            }
            T kept = instance;
            synchronized (stateLock) {
                requireOpen();
                disposals.add(() -> {
                    target.preDestroy(kept);
                    target.dispose(kept);
                    context.release();
                });
            }
            return kept;
        }

        /** Who makes a glue object. */
        private enum Made {
            /** The container, by the constructor CDI chooses. */
            BY_CONTAINER,
            /** The container, by the one constructor, which has no {@code @Inject} of its own. */
            BY_CONTAINER_MARKED,
            /** The scope, as its constructor takes what no bean satisfies. */
            BY_SCOPE
        }

        /**
         * Who makes a glue object: the container, by the constructor {@link Inject} marks or else the one of no
         * arguments, or else the one constructor of the class; the scope when that constructor takes what no bean
         * satisfies.
         */
        private static <T> Made made(BeanManager beans, AnnotatedType<T> annotated) {
            List<AnnotatedConstructor<T>> all = new ArrayList<>(annotated.getConstructors());
            AnnotatedConstructor<T> chosen = null;
            for (AnnotatedConstructor<T> constructor : all) {
                if (constructor.isAnnotationPresent(Inject.class)) {
                    chosen = constructor;
                }
            }
            if (chosen == null) {
                if (all.size() != 1 || all.get(0).getParameters().isEmpty()) {
                    return Made.BY_CONTAINER;
                }
                chosen = all.get(0);
            }
            for (AnnotatedParameter<T> parameter : chosen.getParameters()) {
                if (!satisfied(beans, parameter.getBaseType(), parameter.getAnnotations())) {
                    return Made.BY_SCOPE;
                }
            }
            return chosen.isAnnotationPresent(Inject.class) ? Made.BY_CONTAINER : Made.BY_CONTAINER_MARKED;
        }

        /** What a constructor the scope calls takes: a bean, else what the scope gives of its type. */
        private Object argument(BeanManager beans, Parameter parameter, CreationalContext<?> context) {
            Annotation[] qualifiers = qualifiers(beans, Set.of(parameter.getAnnotations()));
            Type type = parameter.getParameterizedType();
            if (!beans.getBeans(type, qualifiers).isEmpty()) {
                Bean<?> bean = beans.resolve(beans.getBeans(type, qualifiers));
                return beans.getReference(bean, type, context);
            }
            return getInstance(parameter.getType());
        }

        private static boolean satisfied(BeanManager beans, Type type, Set<Annotation> annotations) {
            return !beans.getBeans(type, qualifiers(beans, annotations)).isEmpty();
        }

        private static Annotation[] qualifiers(BeanManager beans, Set<Annotation> annotations) {
            return annotations.stream().filter(annotation -> beans.isQualifier(annotation.annotationType()))
                    .toArray(Annotation[]::new);
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object own = findOwn(type);
            if (own != null) {
                return Optional.of(type.cast(own));
            }
            Optional<T> fromCdi = cdi.findInstance(type);
            return fromCdi.isPresent() ? fromCdi : original.findInstance(type);
        }

        /** Whether the scope's container has a bean of {@code type}, starting it when it has not started. */
        private boolean isBean(Class<?> type) {
            return !cdi.getInstance(BeanManager.class).getBeans(type).isEmpty();
        }

        private @Nullable Object findOwn(Class<?> type) {
            for (ScenarioLifetime current = this; current != null; current = current.enclosing) {
                current.requireOpen();
                if (!current.hasAdded) {
                    continue;
                }
                Object own = ScopedLifetimeSupport.findUniqueAssignableByKey(
                        current.added, type, current.stateLock);
                if (own != null) {
                    return own;
                }
            }
            return null;
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(instance, "instance");
            synchronized (stateLock) {
                requireOpen();
                added.put(type, instance);
                hasAdded = true;
            }
        }

        @Override
        public void onClose(AutoCloseable resource) {
            Objects.requireNonNull(resource, "resource");
            synchronized (stateLock) {
                requireOpen();
            }
            cdi.onClose(resource);
        }

        @Override
        public Lifetime open(String scope) {
            synchronized (stateLock) {
                requireOpen();
                ScenarioLifetime child = new ScenarioLifetime(cdi.open(scope), original, this);
                children.add(child);
                return child;
            }
        }

        @Override
        public Lifetime.Scope enter() {
            Lifetime.Scope cdiScope = cdi.enter();
            Lifetime.Scope originalScope = original.enter();
            return () -> {
                try {
                    originalScope.close();
                } finally {
                    cdiScope.close();
                }
            };
        }

        @Override
        public void close() {
            List<ScenarioLifetime> openChildren;
            List<AutoCloseable> disposing;
            synchronized (stateLock) {
                if (closed) {
                    return;
                }
                closed = true;
                openChildren = new ArrayList<>(children);
                children.clear();
                added.clear();
                disposing = new ArrayList<>(disposals);
                disposals.clear();
                glue.clear();
            }
            if (enclosing != null) {
                synchronized (enclosing.stateLock) {
                    enclosing.children.remove(this);
                }
            }
            Throwable first = null;
            for (ScenarioLifetime child : openChildren) {
                try {
                    child.close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            for (int i = disposing.size() - 1; i >= 0; i--) {
                try {
                    disposing.get(i).close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            try {
                cdi.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
            ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing a CDI scenario lifetime");
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime is closed");
            }
        }
    }
}
