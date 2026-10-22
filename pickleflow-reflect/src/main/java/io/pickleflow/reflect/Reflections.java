package io.pickleflow.reflect;


import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * General class, constructor, method, and field reflection utilities supporting PickleFlow's
 * dependency injection containers, glue scanning, event subscription, and lifecycle invocation.
 *
 * @since 1.0.0
 */
public final class Reflections {

    /**
     * Cache of immutable class hierarchies: the class itself, its superclass chain, then its interfaces
     * breadth-first (excluding {@link Object}).
     */
    private static final ClassValue<List<Class<?>>> HIERARCHY = new ClassValue<>() {
        @Override
        protected List<Class<?>> computeValue(Class<?> type) {
            Set<Class<?>> ordered = new LinkedHashSet<>();
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                ordered.add(c);
            }
            List<Class<?>> queue = new ArrayList<>(ordered);
            for (int i = 0; i < queue.size(); i++) {
                for (Class<?> iface : queue.get(i).getInterfaces()) {
                    if (ordered.add(iface)) {
                        queue.add(iface);
                    }
                }
            }
            return Collections.unmodifiableList(new ArrayList<>(ordered));
        }
    };

    private Reflections() {}

    /**
     * Returns the immutable type hierarchy for {@code type}: the class itself, its superclass chain,
     * and then all implemented/extended interfaces breadth-first (excluding {@link Object}).
     *
     * @param type class or interface to inspect (may be {@code null})
     * @return unmodifiable list of hierarchy types, or empty if {@code type} is {@code null} or {@code Object.class}
     */
    public static List<Class<?>> typeHierarchy(Class<?> type) {
        return type == null ? List.of() : HIERARCHY.get(type);
    }

    /**
     * Returns {@code method} followed by any methods it overrides or implements in superclasses and interfaces,
     * ordered nearest-first. Private and static methods are never treated as overridden.
     *
     * @param method method to inspect (may be {@code null})
     * @return unmodifiable list of methods in override hierarchy
     */
    public static List<Method> methodHierarchy(Method method) {
        if (method == null) {
            return List.of();
        }
        if (Modifier.isPrivate(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) {
            return List.of(method);
        }
        Class<?> declaring = method.getDeclaringClass();
        List<Method> result = new ArrayList<>();
        result.add(method);
        for (Class<?> candidate : typeHierarchy(declaring)) {
            if (candidate == declaring) {
                continue;
            }
            try {
                Method overridden = candidate.getDeclaredMethod(method.getName(), method.getParameterTypes());
                if (!Modifier.isPrivate(overridden.getModifiers()) && !Modifier.isStatic(overridden.getModifiers())) {
                    result.add(overridden);
                }
            } catch (NoSuchMethodException ignored) {
                // Not declared on this hierarchy type; continue walking
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Returns {@code true} when {@code type} is a concrete class eligible for constructor instantiation
     * (not {@code null}, primitive, array, interface, annotation, enum, or abstract).
     *
     * @param type class to inspect
     * @return {@code true} if concrete and instantiable
     */
    public static boolean isInstantiable(Class<?> type) {
        return type != null
                && !type.isPrimitive()
                && !type.isArray()
                && !type.isInterface()
                && !type.isAnnotation()
                && !type.isEnum()
                && !Modifier.isAbstract(type.getModifiers());
    }

    /**
     * Resolves the constructor to use when instantiating {@code type}:
     * <ol>
     *   <li>A single constructor annotated with {@code marker} (directly or meta-annotated), such as a dependency
     *       injection {@code @Inject}. Several such constructors cause a {@link ReflectionException}.</li>
     *   <li>Otherwise, if {@code type} declares exactly one constructor, that constructor.</li>
     *   <li>Otherwise, the zero-argument declared constructor if present.</li>
     *   <li>Otherwise, if {@code type} declares a single {@code public} constructor, that constructor.</li>
     * </ol>
     *
     * <p>The returned constructor has {@link Constructor#trySetAccessible()} attempted before returning.</p>
     *
     * @param type   concrete class to instantiate
     * @param marker annotation marking the constructor to prefer
     * @param <T>    target type
     * @return resolved constructor
     * @throws ReflectionException if {@code type} is not instantiable, declares several {@code marker} constructors,
     *                             or has no unambiguous candidate constructor
     */
    public static <T> Constructor<T> findInjectableConstructor(Class<T> type, Class<? extends Annotation> marker) {
        Objects.requireNonNull(marker, "marker must not be null");
        return findInjectableConstructor(type, ctor -> Annotations.isAnnotated(ctor, marker), marker.getSimpleName());
    }

    /**
     * Resolves the constructor to use when instantiating {@code type}, as
     * {@link #findInjectableConstructor(Class, Class)} does, with the preferred constructor told by a predicate, for
     * markers known only by name (such as {@code jakarta.inject.Inject}, read without depending on it).
     *
     * @param type       concrete class to instantiate
     * @param marked     whether a constructor is marked as the one to prefer
     * @param markerName the marker's simple name, for messages
     * @param <T>        target type
     * @return resolved constructor
     * @throws ReflectionException if {@code type} is not instantiable, declares several marked constructors, or has no
     *                             unambiguous candidate constructor
     */
    @SuppressWarnings("unchecked")
    public static <T> Constructor<T> findInjectableConstructor(Class<T> type, Predicate<? super Constructor<?>> marked,
            String markerName) {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(marked, "marked must not be null");
        Objects.requireNonNull(markerName, "markerName must not be null");
        if (!isInstantiable(type)) {
            throw new ReflectionException("Cannot instantiate non-concrete type: " + type.getName());
        }
        Constructor<?>[] declared = type.getDeclaredConstructors();
        List<Constructor<?>> annotated = new ArrayList<>();
        for (Constructor<?> ctor : declared) {
            if (marked.test(ctor)) {
                annotated.add(ctor);
            }
        }
        if (annotated.size() > 1) {
            throw new ReflectionException(
                    "Type " + type.getName() + " declares multiple @" + markerName + " constructors");
        }
        Constructor<?> chosen = null;
        if (annotated.size() == 1) {
            chosen = annotated.get(0);
        } else if (declared.length == 1) {
            chosen = declared[0];
        } else {
            for (Constructor<?> ctor : declared) {
                if (ctor.getParameterCount() == 0) {
                    chosen = ctor;
                    break;
                }
            }
            if (chosen == null) {
                List<Constructor<?>> publicCtors = new ArrayList<>();
                for (Constructor<?> ctor : declared) {
                    if (Modifier.isPublic(ctor.getModifiers())) {
                        publicCtors.add(ctor);
                    }
                }
                if (publicCtors.size() == 1) {
                    chosen = publicCtors.get(0);
                }
            }
        }
        if (chosen == null) {
            throw new ReflectionException("No @" + markerName + ", single, or zero-argument constructor found on "
                    + type.getName());
        }
        chosen.trySetAccessible();
        return (Constructor<T>) chosen;
    }

    /**
     * Collects all non-synthetic, non-bridge declared methods matching {@code filter} across
     * {@link #typeHierarchy(Class)} (class, superclasses, then interfaces).
     *
     * @param type   target class or interface
     * @param filter predicate selecting matching methods
     * @return unmodifiable list of matching methods
     */
    public static List<Method> findMethods(Class<?> type, Predicate<Method> filter) {
        if (type == null || filter == null) {
            return List.of();
        }
        List<Method> result = new ArrayList<>();
        for (Class<?> candidate : typeHierarchy(type)) {
            for (Method method : candidate.getDeclaredMethods()) {
                if (!method.isSynthetic() && !method.isBridge() && filter.test(method)) {
                    result.add(method);
                }
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    /**
     * Collects the methods of {@code type} matching {@code filter}, each once: a method overridden or hidden by a
     * nearer one is left out, whatever the annotations of either, so an override without an annotation hides the
     * annotated method it overrides. Methods are listed nearest type first, as in {@link #typeHierarchy(Class)}.
     *
     * @param type   target class or interface
     * @param filter predicate selecting matching methods, applied to the nearest declarations only
     * @return unmodifiable list of matching methods
     */
    public static List<Method> findDistinctMethods(Class<?> type, Predicate<Method> filter) {
        if (type == null || filter == null) {
            return List.of();
        }
        Map<String, List<Method>> byName = new HashMap<>();
        List<Method> result = new ArrayList<>();
        for (Method method : findMethods(type, method -> true)) {
            List<Method> sameName = byName.computeIfAbsent(method.getName(), name -> new ArrayList<>());
            if (sameName.stream().noneMatch(nearer -> overrides(nearer, method))) {
                sameName.add(method);
                if (filter.test(method)) {
                    result.add(method);
                }
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    /** Whether {@code nearer}, declared in a subtype, overrides or hides {@code farther} of the same name. */
    private static boolean overrides(Method nearer, Method farther) {
        if (!Arrays.equals(nearer.getParameterTypes(), farther.getParameterTypes())) {
            return false;
        }
        int modifiers = farther.getModifiers();
        if (Modifier.isPrivate(modifiers)) {
            return false;
        }
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers)
                || nearer.getDeclaringClass().getPackageName().equals(farther.getDeclaringClass().getPackageName());
    }

    /**
     * Collects all non-synthetic, non-bridge methods across {@link #typeHierarchy(Class)} annotated or
     * meta-annotated with {@code annotationType}.
     *
     * @param type           target class or interface
     * @param annotationType annotation type (matched directly or via meta-annotations)
     * @return unmodifiable list of annotated methods
     */
    public static List<Method> findAnnotatedMethods(Class<?> type, Class<? extends Annotation> annotationType) {
        if (type == null || annotationType == null) {
            return List.of();
        }
        return findMethods(type, method -> Annotations.isAnnotated(method, annotationType));
    }

    /**
     * Collects all non-synthetic declared fields matching {@code filter} across {@code type} and its superclasses.
     *
     * @param type   target class
     * @param filter predicate selecting matching fields
     * @return unmodifiable list of matching fields
     */
    public static List<Field> findFields(Class<?> type, Predicate<Field> filter) {
        if (type == null || filter == null) {
            return List.of();
        }
        List<Field> result = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (!field.isSynthetic() && filter.test(field)) {
                    result.add(field);
                }
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    /**
     * Collects all non-synthetic fields across {@code type} and its superclasses annotated or
     * meta-annotated with {@code annotationType}.
     *
     * @param type           target class
     * @param annotationType annotation type (matched directly or via meta-annotations)
     * @return unmodifiable list of annotated fields
     */
    public static List<Field> findAnnotatedFields(Class<?> type, Class<? extends Annotation> annotationType) {
        if (type == null || annotationType == null) {
            return List.of();
        }
        return findFields(type, field -> Annotations.isAnnotated(field, annotationType));
    }

    /**
     * Instantiates {@code type} using its zero-argument constructor (accessible if non-public).
     *
     * @param type concrete class declaring a zero-argument constructor
     * @param <T>  instance type
     * @return new instance
     */
    public static <T> T newInstance(Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        if (!isInstantiable(type)) {
            throw new ReflectionException("Cannot instantiate non-concrete type: " + type.getName());
        }
        try {
            Constructor<T> ctor = type.getDeclaredConstructor();
            return newInstance(ctor);
        } catch (NoSuchMethodException e) {
            throw new ReflectionException("No zero-argument constructor found on " + type.getName(), e);
        }
    }

    /**
     * Invokes {@code constructor} with {@code args}, rethrowing target {@link RuntimeException} and
     * {@link Error} directly and wrapping checked exceptions in {@link ReflectionException}.
     *
     * @param constructor constructor to invoke
     * @param args        constructor arguments
     * @param <T>         constructed type
     * @return new instance
     */
    public static <T> T newInstance(Constructor<T> constructor, @Nullable Object... args) {
        Objects.requireNonNull(constructor, "constructor must not be null");
        constructor.trySetAccessible();
        try {
            return constructor.newInstance(args);
        } catch (InvocationTargetException e) {
            throw propagate(unwrapThrowable(e), "Failed to invoke constructor " + constructor);
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            throw new ReflectionException("Failed to invoke constructor " + constructor, e);
        }
    }

    /**
     * Invokes {@code method} on {@code target} with {@code args}, making the method accessible if needed.
     * Target {@link RuntimeException} and {@link Error} are rethrown unwrapped; checked exceptions are wrapped
     * in {@link ReflectionException}.
     *
     * @param method method to invoke
     * @param target receiver instance (or {@code null} for static methods)
     * @param args   method arguments
     * @return method return value, or {@code null} for {@code void}
     */
    public static @Nullable Object invoke(Method method, @Nullable Object target, @Nullable Object... args) {
        Objects.requireNonNull(method, "method must not be null");
        method.trySetAccessible();
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw propagate(unwrapThrowable(e), "Failed to invoke method " + method);
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            throw new ReflectionException("Failed to invoke method " + method, e);
        }
    }

    /**
     * Reads the value of {@code field} from {@code target}, making the field accessible if needed.
     *
     * @param field  field to read
     * @param target owner instance (or {@code null} for static fields)
     * @return field value
     */
    public static @Nullable Object getFieldValue(Field field, @Nullable Object target) {
        Objects.requireNonNull(field, "field must not be null");
        field.trySetAccessible();
        try {
            return field.get(target);
        } catch (IllegalAccessException | IllegalArgumentException e) {
            throw new ReflectionException("Failed to read field " + field, e);
        }
    }

    /**
     * Sets the value of {@code field} on {@code target}, making the field accessible if needed.
     *
     * @param field  field to write
     * @param target owner instance (or {@code null} for static fields)
     * @param value  value to assign
     */
    public static void setFieldValue(Field field, @Nullable Object target, @Nullable Object value) {
        Objects.requireNonNull(field, "field must not be null");
        field.trySetAccessible();
        try {
            field.set(target, value);
        } catch (IllegalAccessException | IllegalArgumentException e) {
            throw new ReflectionException("Failed to write field " + field, e);
        }
    }

    /**
     * Unwraps reflection wrapper exceptions ({@link InvocationTargetException} and
     * {@link UndeclaredThrowableException}) to reveal the underlying cause.
     *
     * @param throwable exception to unwrap
     * @return unwrapped cause ({@code null} for a {@code null} exception, which only unchecked code can pass)
     */
    @SuppressWarnings("NullAway") // a null exception from code NullAway does not check yet still yields null
    public static Throwable unwrapThrowable(Throwable throwable) {
        if (throwable == null) {
            return null;
        }
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = throwable;
        while (seen.add(current)) {
            Throwable next = switch (current) {
                case InvocationTargetException ite -> ite.getTargetException();
                case UndeclaredThrowableException ute -> ute.getUndeclaredThrowable();
                default -> null;
            };
            if (next == null) {
                break;
            }
            current = next;
        }
        return current;
    }

    private static RuntimeException propagate(Throwable unwrapped, String context) {
        return switch (unwrapped) {
            case RuntimeException re -> re;
            case Error err -> throw err;
            case null -> new ReflectionException(context);
            default -> new ReflectionException(context, unwrapped);
        };
    }
}
