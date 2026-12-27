package io.github.pickleflow.runner;

import io.github.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Parameter;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Shared pure-JDK helpers for framework configurers that replace a scope's {@link io.github.pickleflow.injection.api.Lifetime}
 * with a scoped DI context.
 *
 * <p>Centralizes scope normalization, layered {@link Configuration} resolution, dynamic glue constructor injection with
 * cycle detection, unique assignable lookup, and exception aggregation across failure-prone teardown steps.</p>
 */
public final class ScopedLifetimeSupport {

    private static final ThreadLocal<Set<Class<?>>> CREATING = ThreadLocal.withInitial(HashSet::new);

    private ScopedLifetimeSupport() {}

    /**
     * Normalizes a node descriptor scope name to one of PickleFlow's four known lifetimes, defaulting to
     * {@code "scenario"} when absent or unrecognized.
     *
     * @param scope descriptor scope name
     * @return one of {@code run}, {@code feature}, {@code rule}, or {@code scenario}
     */
    public static String resolveScopeName(@Nullable String scope) {
        if (scope == null || scope.isBlank()) {
            return "scenario";
        }
        return switch (scope) {
            case "run", "feature", "rule", "scenario" -> scope;
            default -> "scenario";
        };
    }

    /**
     * Returns a {@link Configuration} that consults {@code primary} first and falls back to {@code fallback} when a
     * key is absent or empty.
     *
     * @param primary  highest-precedence configuration (for example the scoped context's environment)
     * @param fallback lower-precedence fallback configuration (for example the runner's configuration)
     * @return layered configuration
     */
    public static Configuration layeredConfiguration(Configuration primary, Configuration fallback) {
        Objects.requireNonNull(primary, "primary");
        Objects.requireNonNull(fallback, "fallback");
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
                Optional<T> first = primary.get(key, clazz);
                return first.isPresent() ? first : fallback.get(key, clazz);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
                List<T> first = primary.getList(key, elementType);
                return !first.isEmpty() ? first : fallback.getList(key, elementType);
            }
        };
    }

    /**
     * Returns whether {@code type} is a concrete class eligible for per-lifetime dynamic glue instantiation.
     *
     * @param type                   candidate class
     * @param frameworkBeanPredicate returns {@code true} when {@code type} looks like a framework-managed bean that
     *                               must not be silently instantiated
     * @param excludedPrefixes       package prefixes never auto-instantiated (for example {@code org.springframework.})
     * @return {@code true} when eligible for dynamic glue construction
     */
    public static boolean isInstantiableGlueClass(Class<?> type, Predicate<Class<?>> frameworkBeanPredicate,
                                                    String... excludedPrefixes) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(frameworkBeanPredicate, "frameworkBeanPredicate");
        if (type.isInterface() || type.isPrimitive() || type.isArray() || type.isEnum() || type.isAnnotation()
                || Modifier.isAbstract(type.getModifiers()) || type.getDeclaredConstructors().length == 0) {
            return false;
        }
        String pkg = type.getPackageName();
        if (pkg.startsWith("java.") || pkg.startsWith("javax.") || pkg.startsWith("jakarta.")) {
            return false;
        }
        for (String prefix : excludedPrefixes) {
            if (pkg.startsWith(prefix)) {
                return false;
            }
        }
        return !frameworkBeanPredicate.test(type);
    }

    /**
     * Instantiates {@code glueType} using constructor injection via {@code dependencyResolver}, detecting circular
     * constructor dependencies on the current thread.
     *
     * @param glueType           concrete glue class to construct
     * @param injectAnnotation   framework injection annotation marking a preferred constructor (for example
     *                           {@code Autowired} or {@code Inject})
     * @param dependencyResolver resolves each constructor parameter type
     * @return newly constructed instance
     * @throws IllegalStateException    on circular dependencies
     * @throws NoSuchElementException   when a constructor parameter cannot be resolved
     * @throws IllegalArgumentException when no unique constructor can be selected or reflection fails
     */
    public static Object instantiateDynamic(Class<?> glueType,
                                            Class<? extends Annotation> injectAnnotation,
                                            Function<Class<?>, Object> dependencyResolver) {
        Objects.requireNonNull(dependencyResolver, "dependencyResolver");
        return instantiateWith(glueType, injectAnnotation, parameter -> dependencyResolver.apply(parameter.getType()));
    }

    /**
     * Instantiates {@code glueType} as {@link #instantiateDynamic} does, resolving each constructor parameter from the
     * parameter itself, so a framework can honour what it declares: its qualifiers, a property it names, its generic
     * type.
     *
     * @param glueType          concrete glue class to construct
     * @param injectAnnotation  framework injection annotation marking a preferred constructor
     * @param parameterResolver resolves each constructor parameter
     * @return newly constructed instance
     * @throws IllegalStateException    on circular dependencies
     * @throws NoSuchElementException   when a constructor parameter cannot be resolved
     * @throws IllegalArgumentException when no unique constructor can be selected or reflection fails
     */
    public static Object instantiateWith(Class<?> glueType,
                                         Class<? extends Annotation> injectAnnotation,
                                         Function<Parameter, Object> parameterResolver) {
        Objects.requireNonNull(glueType, "glueType");
        Objects.requireNonNull(injectAnnotation, "injectAnnotation");
        Objects.requireNonNull(parameterResolver, "parameterResolver");

        Set<Class<?>> creating = CREATING.get();
        if (!creating.add(glueType)) {
            throw new IllegalStateException(
                    "Circular dependency detected while creating glue class " + glueType.getName());
        }
        try {
            Constructor<?> constructor = selectConstructor(glueType, injectAnnotation);
            Parameter[] parameters = constructor.getParameters();
            Object[] args = new Object[parameters.length];
            for (int i = 0; i < parameters.length; i++) {
                try {
                    args[i] = parameterResolver.apply(parameters[i]);
                } catch (NoSuchElementException e) {
                    throw new NoSuchElementException("Cannot satisfy constructor parameter " + i + " ("
                            + parameters[i].getType().getName() + ") of glue class " + glueType.getName()
                            + ": " + e.getMessage());
                }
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
                CREATING.remove();
            }
        }
    }

    /**
     * Selects the constructor for dynamic glue instantiation: a single constructor annotated with
     * {@code injectAnnotation}, else the sole declared constructor, else the no-argument constructor.
     *
     * @param glueType         glue class
     * @param injectAnnotation preferred constructor annotation
     * @return chosen constructor
     */
    public static Constructor<?> selectConstructor(Class<?> glueType, Class<? extends Annotation> injectAnnotation) {
        Constructor<?>[] declared = glueType.getDeclaredConstructors();
        List<Constructor<?>> annotated = new ArrayList<>();
        for (Constructor<?> ctor : declared) {
            if (ctor.isAnnotationPresent(injectAnnotation)) {
                annotated.add(ctor);
            }
        }
        if (annotated.size() == 1) {
            return annotated.get(0);
        }
        if (annotated.size() > 1) {
            throw new IllegalArgumentException(
                    "Glue class declares multiple @" + injectAnnotation.getSimpleName() + " constructors: "
                            + glueType.getName());
        }
        if (declared.length == 1) {
            return declared[0];
        }
        try {
            return glueType.getDeclaredConstructor();
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(
                    "Glue class has multiple constructors and none annotated with @"
                            + injectAnnotation.getSimpleName() + " or no-arg: " + glueType.getName(), e);
        }
    }

    /**
     * Finds the unique entry in {@code map} whose key matches or is assignable to {@code wanted}, synchronized on
     * {@code guard}.
     *
     * @param map    key-to-instance map
     * @param wanted requested type
     * @param guard  lock guarding {@code map}
     * @return matching instance, or {@code null} when absent
     * @throws IllegalStateException when multiple entries match {@code wanted}
     */
    @SuppressWarnings("SynchronizationOnLocalVariableOrMethodParameter")
    public static @Nullable Object findUniqueAssignableByKey(Map<Class<?>, Object> map, Class<?> wanted,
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

    /**
     * Records {@code next} as a suppressed failure on {@code first} (unless identical), or returns {@code next} if
     * {@code first} is {@code null}.
     *
     * @param first first failure seen so far, or {@code null}
     * @param next  new failure
     * @return aggregated primary failure
     */
    @SuppressWarnings("ReferenceEquality") // addSuppressed rejects the exact same throwable instance
    public static Throwable recordFailure(@Nullable Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }

    /**
     * Rethrows {@code first} if non-null, wrapping checked exceptions in {@link IllegalStateException} with
     * {@code contextMessage}.
     *
     * @param first          aggregated failure, or {@code null}
     * @param contextMessage message used when wrapping a checked exception
     */
    public static void rethrowIfFailed(@Nullable Throwable first, String contextMessage) {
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
            throw new IllegalStateException(contextMessage, first);
        }
    }
}
