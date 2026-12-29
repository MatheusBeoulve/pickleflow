package io.github.pickleflow.injection.guice.internal;

import com.google.inject.AbstractModule;
import com.google.inject.ImplementedBy;
import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Provider;
import com.google.inject.ProvidedBy;
import com.google.inject.ProvisionException;
import com.google.inject.Scope;
import com.google.inject.ScopeAnnotation;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.guice.FeatureScoped;
import io.github.pickleflow.injection.guice.RuleScoped;
import io.github.pickleflow.injection.guice.RunScoped;
import io.github.pickleflow.injection.guice.ScenarioScoped;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

import static io.github.pickleflow.injection.guice.internal.GuiceLifetime.currentLifetime;

/** Guice module registering PickleFlow scopes, glue classes, and root instances. */
final class PickleFlowScopeModule extends AbstractModule {

    private final Set<Class<?>> glueClasses;
    private final Map<Class<?>, Object> rootInstances;
    private final Set<Key<?>> userBoundKeys;

    PickleFlowScopeModule(Set<Class<?>> glueClasses, Map<Class<?>, Object> rootInstances,
                                  Set<Key<?>> userBoundKeys) {
        this.glueClasses = glueClasses;
        this.rootInstances = rootInstances;
        this.userBoundKeys = userBoundKeys;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    protected void configure() {
        Scope currentScope = new LifetimeScope(null);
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
    private void bindSharedDependencies(Scope currentScope) {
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

    private <T> void bindGlue(Class<T> glueClass, Scope currentScope) {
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
