package io.github.pickleflow.starter.standalone;

import com.google.inject.BindingAnnotation;
import com.google.inject.ConfigurationException;
import com.google.inject.ImplementedBy;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Module;
import com.google.inject.ProvidedBy;
import com.google.inject.ScopeAnnotation;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.ContextConfigurer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import jakarta.inject.Qualifier;
import jakarta.inject.Scope;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs each scope it configures with the injector of a {@link GuiceScenarios} class, as that annotation describes:
 * the injector is made once in a run from the class's modules, with the run's {@link Configuration} bound, and closes
 * when the run ends; each scope gets the glue the injector would build anew for each lookup made once for it.
 *
 * <p>A scope's lifetime looks up what the scope was given first, then its glue made for it, then what a module binds
 * or a scope annotation scopes, then what the run gives, and makes the rest as glue, once for the scope. Guice makes
 * it, its modules' interceptors applied, when the constructor Guice would call, annotated {@code @Inject} or else one
 * of no arguments, takes only what Guice gives; else the scope makes it, with the constructor annotated
 * {@code @Inject}, else its only one, its parameters looked up the same way, those with a binding annotation by their
 * key, and Guice injects its {@code @Inject} fields and methods, no interceptor applied.</p>
 */
public final class GuiceScenariosConfigurer implements ContextConfigurer {

    private static final Object LOCK = new Object();
    /** The run lifetimes of the injectors made in the run, by the class describing them. */
    private static final Map<Class<?>, Lifetime> RUNS = new LinkedHashMap<>();
    /** Closes the run's injectors when it ends; handed once per run however often. */
    private static final AutoCloseable RELEASE_AT_RUN_END = GuiceScenariosConfigurer::clearCache;

    private final Class<?> scenariosClass;
    private final List<Class<? extends Module>> modules;

    /**
     * Creates a configurer giving scopes the injector {@code scenariosClass} describes: the constructor
     * {@link GuiceScenarios} binds a class with.
     *
     * @param scenariosClass a class annotated with {@link GuiceScenarios}
     * @throws IllegalArgumentException when {@code scenariosClass} is not annotated with it
     */
    public GuiceScenariosConfigurer(Class<?> scenariosClass) {
        this.scenariosClass = Objects.requireNonNull(scenariosClass, "scenariosClass");
        GuiceScenarios annotation = scenariosClass.getAnnotation(GuiceScenarios.class);
        if (annotation == null) {
            throw new IllegalArgumentException("Guice scenarios need a class annotated with @GuiceScenarios: "
                    + scenariosClass.getName());
        }
        this.modules = List.of(annotation.modules());
    }

    /** Closes the run lifetimes of the injectors made so far; scopes using them keep theirs until they end. */
    public static void clearCache() {
        List<Lifetime> runs;
        synchronized (LOCK) {
            runs = new ArrayList<>(RUNS.values());
            RUNS.clear();
        }
        Throwable first = null;
        for (Lifetime run : runs) {
            try {
                run.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
        }
        ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing Guice scenario injectors");
    }

    @Override
    public void configure(ConfigurationScope scope) {
        Objects.requireNonNull(scope, "scope");
        scope.onRunEnd(RELEASE_AT_RUN_END);
        Lifetime original = scope.lifetime();
        Lifetime run = runLifetime(original);
        Lifetime guice = run.open(ScopedLifetimeSupport.resolveScopeName(scope.node().descriptor().scope()));
        ScenarioLifetime lifetime = new ScenarioLifetime(guice, original, null);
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

    /** The run lifetime of this class's injector, made with it on its first scope in the run. */
    private Lifetime runLifetime(Lifetime original) {
        synchronized (LOCK) {
            Lifetime existing = RUNS.get(scenariosClass);
            if (existing != null) {
                return existing;
            }
            List<Module> made = new ArrayList<>();
            for (Class<? extends Module> module : modules) {
                made.add(newModule(module));
            }
            GuiceObjectContainer container = new GuiceObjectContainer(made);
            original.findInstance(Configuration.class)
                    .ifPresent(configuration -> container.addInstance(Configuration.class, configuration));
            Lifetime run = container.open("run");
            RUNS.put(scenariosClass, run);
            return run;
        }
    }

    private Module newModule(Class<? extends Module> type) {
        try {
            Constructor<? extends Module> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Failed making module " + type.getName() + " of "
                    + scenariosClass.getName(), e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("A module of @GuiceScenarios needs a constructor taking nothing: "
                    + type.getName() + " of " + scenariosClass.getName(), e);
        }
    }

    /** Whether Guice gives {@code type} itself: a module binds it, a scope annotation scopes it, or it names how. */
    private static boolean guiceGives(Injector injector, Class<?> type) {
        if (injector.getBindings().containsKey(Key.get(type))
                || type.isAnnotationPresent(ImplementedBy.class) || type.isAnnotationPresent(ProvidedBy.class)) {
            return true;
        }
        for (Annotation annotation : type.getAnnotations()) {
            Class<? extends Annotation> annotationType = annotation.annotationType();
            if (annotationType.isAnnotationPresent(ScopeAnnotation.class)
                    || annotationType.isAnnotationPresent(Scope.class)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasGuiceInjectConstructor(Class<?> type) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (constructor.isAnnotationPresent(com.google.inject.Inject.class)) {
                return true;
            }
        }
        return false;
    }

    /** A scope's lifetime on an injector's lifetime of the scope, with the glue made for it. */
    private static final class ScenarioLifetime implements Lifetime {

        private final Lifetime guice;
        private final Lifetime original;
        private final @Nullable ScenarioLifetime enclosing;
        private final Map<Class<?>, Object> added = new LinkedHashMap<>();
        private final Map<Class<?>, Object> glue = new LinkedHashMap<>();
        private final List<AutoCloseable> closeables = new ArrayList<>();
        private final List<AutoCloseable> owned = new ArrayList<>();
        private final List<ScenarioLifetime> children = new ArrayList<>();
        private final Object stateLock = new Object();
        private boolean closed;

        private ScenarioLifetime(Lifetime guice, Lifetime original, @Nullable ScenarioLifetime enclosing) {
            this.guice = guice;
            this.original = original;
            this.enclosing = enclosing;
        }

        @Override
        @SuppressWarnings("try") // the entered scope makes the scope's Guice objects resolvable
        public <T> T getInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object found = findOwn(type);
            if (found != null) {
                return type.cast(found);
            }
            Injector injector = injector();
            if (guiceGives(injector, type)) {
                try (Lifetime.Scope ignored = enter()) {
                    return guice.getInstance(type);
                }
            }
            Optional<T> given = original.findInstance(type);
            if (given.isPresent()) {
                return given.get();
            }
            if (ScopedLifetimeSupport.isInstantiableGlueClass(type, ignored -> false, "com.google.inject.")) {
                return type.cast(makeGlue(type, injector));
            }
            try (Lifetime.Scope ignored = enter()) {
                return guice.getInstance(type);
            }
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Objects.requireNonNull(type, "type");
            Object found = findOwn(type);
            if (found != null) {
                return Optional.of(type.cast(found));
            }
            Optional<T> fromGuice = guice.findInstance(type);
            return fromGuice.isPresent() ? fromGuice : original.findInstance(type);
        }

        private @Nullable Object findOwn(Class<?> type) {
            for (ScenarioLifetime current = this; current != null; current = current.enclosing) {
                synchronized (current.stateLock) {
                    current.requireOpen();
                    Object own = current.added.get(type);
                    if (own == null) {
                        own = current.glue.get(type);
                    }
                    if (own != null) {
                        return own;
                    }
                }
            }
            return null;
        }

        private Injector injector() {
            return guice.getInstance(Injector.class);
        }

        /**
         * What a glue constructor's parameter takes: one with a binding annotation, such as {@code @Named}, or of a
         * generic type, such as a {@code Provider}, by its key, as Guice gives a constructor's; any other, by its type,
         * as {@link #getInstance} gives it.
         */
        private Object constructorArgument(Parameter parameter, Injector injector) {
            Annotation binding = bindingAnnotation(parameter);
            Type type = parameter.getParameterizedType();
            if (binding == null && !(type instanceof ParameterizedType)) {
                return getInstance(parameter.getType());
            }
            Key<?> key = binding == null ? Key.get(type) : Key.get(type, binding);
            try {
                return injector.getInstance(key);
            } catch (ConfigurationException e) {
                throw (NoSuchElementException) new NoSuchElementException(e.getMessage()).initCause(e);
            }
        }

        @SuppressWarnings("try")
        private Object makeGlue(Class<?> type, Injector injector) {
            Object made;
            try (Lifetime.Scope ignored = enter()) {
                made = guiceConstructs(type, injector) ? constructedByGuice(type, injector) : null;
            }
            if (made == null) {
                made = madeByScope(type, injector);
            }
            synchronized (stateLock) {
                requireOpen();
                Object raced = glue.putIfAbsent(type, made);
                if (raced != null) {
                    return raced;
                }
                if (made instanceof AutoCloseable closeable) {
                    closeables.add(closeable);
                }
                return made;
            }
        }

        /** A glue object Guice makes, its interceptors applied; {@code null} when Guice cannot bind its class. */
        private static @Nullable Object constructedByGuice(Class<?> type, Injector injector) {
            try {
                return injector.getInstance(type);
            } catch (ConfigurationException e) {
                return null;
            }
        }

        /**
         * Whether Guice makes a glue object of {@code type}, as it makes what it binds just in time: so when the
         * constructor Guice would call, the one {@code @Inject} marks or else one of no arguments, not private, takes
         * only what Guice gives; one that takes other glue is made by the scope, which gives the scope's.
         */
        private static boolean guiceConstructs(Class<?> type, Injector injector) {
            Constructor<?> chosen = null;
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                if (constructor.isAnnotationPresent(com.google.inject.Inject.class)
                        || constructor.isAnnotationPresent(jakarta.inject.Inject.class)) {
                    chosen = constructor;
                }
            }
            if (chosen == null) {
                try {
                    chosen = type.getDeclaredConstructor();
                } catch (NoSuchMethodException e) {
                    return false;
                }
                if (Modifier.isPrivate(chosen.getModifiers())) {
                    return false;
                }
            }
            for (Parameter parameter : chosen.getParameters()) {
                Annotation binding = bindingAnnotation(parameter);
                Key<?> key = binding == null ? Key.get(parameter.getParameterizedType())
                        : Key.get(parameter.getParameterizedType(), binding);
                if (injector.getExistingBinding(key) == null
                        && (binding != null || !guiceGives(injector, parameter.getType()))) {
                    return false;
                }
            }
            return true;
        }

        private static @Nullable Annotation bindingAnnotation(Parameter parameter) {
            Annotation binding = null;
            for (Annotation annotation : parameter.getAnnotations()) {
                Class<? extends Annotation> kind = annotation.annotationType();
                if (kind.isAnnotationPresent(BindingAnnotation.class) || kind.isAnnotationPresent(Qualifier.class)) {
                    binding = annotation;
                }
            }
            return binding;
        }

        @SuppressWarnings("try")
        private Object madeByScope(Class<?> type, Injector injector) {
            Object made;
            try (Lifetime.Scope ignored = enter()) {
                made = ScopedLifetimeSupport.instantiateWith(type,
                        hasGuiceInjectConstructor(type) ? com.google.inject.Inject.class : jakarta.inject.Inject.class,
                        parameter -> constructorArgument(parameter, injector));
                injector.injectMembers(made);
            }
            return made;
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(instance, "instance");
            synchronized (stateLock) {
                requireOpen();
                added.put(type, instance);
            }
        }

        @Override
        public void onClose(AutoCloseable resource) {
            Objects.requireNonNull(resource, "resource");
            synchronized (stateLock) {
                requireOpen();
                owned.add(resource);
            }
        }

        @Override
        public Lifetime open(String scope) {
            synchronized (stateLock) {
                requireOpen();
                ScenarioLifetime child = new ScenarioLifetime(guice.open(scope), original, this);
                children.add(child);
                return child;
            }
        }

        @Override
        public Lifetime.Scope enter() {
            Lifetime.Scope guiceScope = guice.enter();
            Lifetime.Scope originalScope = original.enter();
            return new Lifetime.Scope() {
                private boolean exited;

                @Override
                public void close() {
                    if (exited) {
                        return;
                    }
                    exited = true;
                    try {
                        originalScope.close();
                    } finally {
                        guiceScope.close();
                    }
                }
            };
        }

        @Override
        public void close() {
            List<ScenarioLifetime> openChildren;
            List<AutoCloseable> closing = new ArrayList<>();
            synchronized (stateLock) {
                if (closed) {
                    return;
                }
                closed = true;
                openChildren = new ArrayList<>(children);
                List<AutoCloseable> made = new ArrayList<>(closeables);
                Collections.reverse(made);
                List<AutoCloseable> handed = new ArrayList<>(owned);
                Collections.reverse(handed);
                // the glue made for the scope closes first, then its Guice objects, then what it was handed
                closing.addAll(made);
                closing.add(guice);
                closing.addAll(handed);
                children.clear();
                added.clear();
                glue.clear();
                closeables.clear();
                owned.clear();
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
            for (AutoCloseable closeable : closing) {
                try {
                    closeable.close();
                } catch (Throwable e) {
                    first = ScopedLifetimeSupport.recordFailure(first, e);
                }
            }
            ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing a Guice scenario lifetime");
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("Lifetime is closed");
            }
        }
    }
}
