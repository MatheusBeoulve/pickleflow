package io.pickleflow.reflect;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Reflection utilities for inspecting, boxing, constructing, and comparing {@link java.lang.reflect.Type}
 * instances across PickleFlow's dependency injection, expression evaluation, and step parameter conversion APIs.
 *
 * @since 1.0.0
 */
public final class Types {

    private static final Map<Class<?>, Class<?>> PRIMITIVE_TO_WRAPPER = Map.of(
            boolean.class, Boolean.class,
            byte.class, Byte.class,
            short.class, Short.class,
            char.class, Character.class,
            int.class, Integer.class,
            long.class, Long.class,
            float.class, Float.class,
            double.class, Double.class,
            void.class, Void.class
    );

    private static final Map<Class<?>, Class<?>> WRAPPER_TO_PRIMITIVE = invert(PRIMITIVE_TO_WRAPPER);

    private Types() {}

    /**
     * Resolves the erased raw {@link Class} for any reflection {@link Type}.
     *
     * @param type reflection type
     * @return erased raw class ({@code null} for a {@code null} type, which only unchecked code can pass)
     */
    @SuppressWarnings("NullAway") // a null type from code NullAway does not check yet still yields null
    public static Class<?> rawClass(Type type) {
        return switch (type) {
            case null -> null;
            case Class<?> clazz -> clazz;
            case ParameterizedType pt -> rawClass(pt.getRawType());
            case GenericArrayType gat -> {
                Class<?> component = rawClass(gat.getGenericComponentType());
                yield component != null ? Array.newInstance(component, 0).getClass() : null;
            }
            case TypeVariable<?> tv -> tv.getBounds().length > 0 ? rawClass(tv.getBounds()[0]) : Object.class;
            case WildcardType wt -> wt.getUpperBounds().length > 0 ? rawClass(wt.getUpperBounds()[0]) : Object.class;
            default -> Object.class;
        };
    }

    /**
     * Returns the actual generic type arguments if {@code type} is a {@link ParameterizedType},
     * otherwise an empty list.
     *
     * @param type reflection type
     * @return immutable list of type arguments
     */
    public static List<Type> typeArguments(Type type) {
        if (type instanceof ParameterizedType pt) {
            return List.of(pt.getActualTypeArguments());
        }
        return List.of();
    }

    /**
     * Returns the generic type argument at {@code index} if {@code type} is a {@link ParameterizedType}
     * with enough arguments, otherwise empty.
     *
     * @param type  reflection type
     * @param index zero-based argument index
     * @return optional type argument
     */
    public static Optional<Type> typeArgument(Type type, int index) {
        if (index < 0 || !(type instanceof ParameterizedType pt)) {
            return Optional.empty();
        }
        Type[] args = pt.getActualTypeArguments();
        return index < args.length ? Optional.of(args[index]) : Optional.empty();
    }

    /**
     * Creates a {@link ParameterizedType} for {@code rawType} and {@code typeArguments}, inferring the owner
     * type from {@link Class#getDeclaringClass()}.
     *
     * @param rawType       parameterized raw class or interface
     * @param typeArguments actual type arguments matching {@code rawType}'s type parameters
     * @return immutable {@link ParameterizedType} interoperable with JDK reflection types
     */
    public static ParameterizedType parameterizedOf(Class<?> rawType, Type... typeArguments) {
        Objects.requireNonNull(rawType, "rawType must not be null");
        return parameterizedWithOwner(rawType.getDeclaringClass(), rawType, typeArguments);
    }

    /**
     * Creates a {@link ParameterizedType} with an explicit owner type.
     *
     * @param ownerType     enclosing owner type, or {@code null} for top-level types
     * @param rawType       parameterized raw class or interface
     * @param typeArguments actual type arguments matching {@code rawType}'s type parameters
     * @return immutable {@link ParameterizedType} interoperable with JDK reflection types
     */
    public static ParameterizedType parameterizedWithOwner(@Nullable Type ownerType, Class<?> rawType,
                                                           Type... typeArguments) {
        Objects.requireNonNull(rawType, "rawType must not be null");
        Type[] args = typeArguments != null ? typeArguments.clone() : new Type[0];
        for (int i = 0; i < args.length; i++) {
            Objects.requireNonNull(args[i], "typeArguments[" + i + "] must not be null");
        }
        if (rawType.getTypeParameters().length != args.length) {
            throw new IllegalArgumentException("Expected " + rawType.getTypeParameters().length
                    + " type argument(s) for " + rawType.getName() + " but got " + args.length);
        }
        return new ParameterizedTypeImpl(ownerType, rawType, args);
    }

    /**
     * Returns the wrapper class if {@code type} is a primitive (or {@code void}), otherwise {@code type} itself.
     *
     * @param type class to box
     * @return wrapper class or original class ({@code null} for a {@code null} type, which only unchecked code can
     *         pass)
     */
    @SuppressWarnings("NullAway") // a null type from code NullAway does not check yet still yields null
    public static Class<?> box(Class<?> type) {
        return type == null ? null : PRIMITIVE_TO_WRAPPER.getOrDefault(type, type);
    }

    /**
     * Returns the value a variable of {@code type} holds before it is assigned: zero or {@code false} for a primitive,
     * {@code null} for any other type.
     *
     * @param type the variable's class (may be {@code null})
     * @return the default value
     */
    public static @Nullable Object defaultValue(@Nullable Class<?> type) {
        return type != null && type.isPrimitive() && type != void.class ? Array.get(Array.newInstance(type, 1), 0) : null;
    }

    /**
     * Returns the primitive class if {@code type} is a wrapper (or {@code Void}), otherwise {@code type} itself.
     *
     * @param type class to unbox
     * @return primitive class or original class ({@code null} for a {@code null} type, which only unchecked code can
     *         pass)
     */
    @SuppressWarnings("NullAway") // a null type from code NullAway does not check yet still yields null
    public static Class<?> unbox(Class<?> type) {
        return type == null ? null : WRAPPER_TO_PRIMITIVE.getOrDefault(type, type);
    }

    /**
     * Determines whether a value of type {@code from} is assignable to a target of type {@code to},
     * accounting for primitive/wrapper boxing, class inheritance, and generic {@link ParameterizedType} /
     * {@link WildcardType} compatibility.
     *
     * @param from source type
     * @param to   target type
     * @return {@code true} if assignable
     */
    public static boolean isAssignable(Type from, Type to) {
        if (from == null || to == null) {
            return false;
        }
        if (from.equals(to)) {
            return true;
        }
        if (to instanceof Class<?> toClass) {
            return isRawAssignable(rawClass(from), toClass);
        }
        if (to instanceof ParameterizedType toPt) {
            return isParameterizedAssignable(from, toPt);
        }
        if (to instanceof GenericArrayType toGat) {
            Class<?> fromClass = rawClass(from);
            if (from instanceof GenericArrayType fromGat) {
                return isAssignable(fromGat.getGenericComponentType(), toGat.getGenericComponentType());
            }
            return fromClass != null && fromClass.isArray()
                    && isAssignable(fromClass.getComponentType(), toGat.getGenericComponentType());
        }
        if (to instanceof WildcardType toWt) {
            for (Type upper : toWt.getUpperBounds()) {
                if (!isAssignable(from, upper)) {
                    return false;
                }
            }
            for (Type lower : toWt.getLowerBounds()) {
                if (!isAssignable(lower, from)) {
                    return false;
                }
            }
            return true;
        }
        Class<?> fromRaw = rawClass(from);
        Class<?> toRaw = rawClass(to);
        return fromRaw != null && toRaw != null && isRawAssignable(fromRaw, toRaw);
    }

    /**
     * Views {@code type} as its supertype {@code supertype}, with the type arguments its declaration binds: a
     * {@code class MoneyConverter implements Converter<String, Money>} is a {@code Converter<String, Money>}. Type
     * arguments it leaves open remain type variables, and a raw supertype is returned as its {@link Class}.
     *
     * @param type      the type to view
     * @param supertype a class or interface {@code type} extends or implements
     * @return {@code type} as {@code supertype}, or empty if it is not one
     */
    public static Optional<Type> asSupertype(Type type, Class<?> supertype) {
        Class<?> raw = rawClass(type);
        if (raw == null || supertype == null || !supertype.isAssignableFrom(raw)) {
            return Optional.empty();
        }
        Type resolved = resolveSupertype(type, supertype);
        return Optional.of(rawClass(resolved) == supertype ? resolved : supertype);
    }

    private static boolean isRawAssignable(Class<?> from, Class<?> to) {
        if (from == null || to == null) {
            return false;
        }
        if (from == void.class || to == void.class) {
            return from == to;
        }
        if (to.isAssignableFrom(from)) {
            return true;
        }
        if (from.isPrimitive() || to.isPrimitive()) {
            return box(to).isAssignableFrom(box(from));
        }
        return false;
    }

    private static boolean isParameterizedAssignable(Type from, ParameterizedType to) {
        Class<?> toRaw = rawClass(to.getRawType());
        Class<?> fromRaw = rawClass(from);
        if (toRaw == null || fromRaw == null || !toRaw.isAssignableFrom(fromRaw)) {
            return false;
        }
        Type resolvedFrom = resolveSupertype(from, toRaw);
        if (!(resolvedFrom instanceof ParameterizedType fromPt)) {
            // Raw source type matched target raw type (unchecked conversion)
            return true;
        }
        Type[] fromArgs = fromPt.getActualTypeArguments();
        Type[] toArgs = to.getActualTypeArguments();
        if (fromArgs.length != toArgs.length) {
            return false;
        }
        for (int i = 0; i < toArgs.length; i++) {
            if (!matchesTypeArgument(fromArgs[i], toArgs[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesTypeArgument(Type fromArg, Type toArg) {
        if (fromArg.equals(toArg)) {
            return true;
        }
        if (toArg instanceof WildcardType toWt) {
            return isAssignable(fromArg, toWt);
        }
        return false;
    }

    private static Type resolveSupertype(Type current, Class<?> targetRaw) {
        Class<?> raw = rawClass(current);
        if (raw == null || raw == targetRaw) {
            return current;
        }
        if (targetRaw.isInterface()) {
            for (Type iface : raw.getGenericInterfaces()) {
                Class<?> ifaceRaw = rawClass(iface);
                if (ifaceRaw == targetRaw) {
                    return bindTypeVariables(iface, current, raw);
                }
                if (ifaceRaw != null && targetRaw.isAssignableFrom(ifaceRaw)) {
                    Type bound = bindTypeVariables(iface, current, raw);
                    return resolveSupertype(bound, targetRaw);
                }
            }
        }
        Type superClass = raw.getGenericSuperclass();
        if (superClass != null) {
            Class<?> superRaw = rawClass(superClass);
            if (superRaw == targetRaw) {
                return bindTypeVariables(superClass, current, raw);
            }
            if (superRaw != null && targetRaw.isAssignableFrom(superRaw)) {
                Type bound = bindTypeVariables(superClass, current, raw);
                return resolveSupertype(bound, targetRaw);
            }
        }
        return current;
    }

    private static Type bindTypeVariables(Type genericTarget, Type subType, Class<?> subRaw) {
        if (!(genericTarget instanceof ParameterizedType targetPt)
                || !(subType instanceof ParameterizedType subPt)) {
            return genericTarget;
        }
        TypeVariable<?>[] params = subRaw.getTypeParameters();
        Type[] subArgs = subPt.getActualTypeArguments();
        if (params.length == 0 || params.length != subArgs.length) {
            return genericTarget;
        }
        Map<TypeVariable<?>, Type> bindings = new HashMap<>(params.length * 2);
        for (int i = 0; i < params.length; i++) {
            bindings.put(params[i], subArgs[i]);
        }
        return substituteTypeVariables(targetPt, bindings);
    }

    private static Type substituteTypeVariables(Type type, Map<TypeVariable<?>, Type> bindings) {
        if (type == null || bindings.isEmpty()) {
            return type;
        }
        if (type instanceof TypeVariable<?> tv) {
            return bindings.getOrDefault(tv, tv);
        }
        if (type instanceof ParameterizedType pt) {
            Type owner = pt.getOwnerType();
            Type newOwner = owner != null ? substituteTypeVariables(owner, bindings) : null;
            boolean changed = !Objects.equals(owner, newOwner);
            Type[] args = pt.getActualTypeArguments();
            Type[] newArgs = new Type[args.length];
            for (int i = 0; i < args.length; i++) {
                newArgs[i] = substituteTypeVariables(args[i], bindings);
                if (!Objects.equals(args[i], newArgs[i])) {
                    changed = true;
                }
            }
            if (!changed) {
                return pt;
            }
            return parameterizedWithOwner(newOwner, rawClass(pt.getRawType()), newArgs);
        }
        if (type instanceof GenericArrayType gat) {
            Type component = gat.getGenericComponentType();
            Type newComponent = substituteTypeVariables(component, bindings);
            if (Objects.equals(component, newComponent)) {
                return gat;
            }
            if (newComponent instanceof Class<?> c) {
                return Array.newInstance(c, 0).getClass();
            }
            return new GenericArrayTypeImpl(newComponent);
        }
        if (type instanceof WildcardType wt) {
            Type[] uppers = wt.getUpperBounds();
            Type[] lowers = wt.getLowerBounds();
            Type[] newUppers = new Type[uppers.length];
            Type[] newLowers = new Type[lowers.length];
            boolean changed = false;
            for (int i = 0; i < uppers.length; i++) {
                newUppers[i] = substituteTypeVariables(uppers[i], bindings);
                changed |= !Objects.equals(uppers[i], newUppers[i]);
            }
            for (int i = 0; i < lowers.length; i++) {
                newLowers[i] = substituteTypeVariables(lowers[i], bindings);
                changed |= !Objects.equals(lowers[i], newLowers[i]);
            }
            return changed ? new WildcardTypeImpl(newUppers, newLowers) : wt;
        }
        return type;
    }

    private static Map<Class<?>, Class<?>> invert(Map<Class<?>, Class<?>> map) {
        Map<Class<?>, Class<?>> inverted = new HashMap<>(map.size() * 2);
        map.forEach((primitive, wrapper) -> inverted.put(wrapper, primitive));
        return Map.copyOf(inverted);
    }

    private static final class ParameterizedTypeImpl implements ParameterizedType {
        private final @Nullable Type ownerType;
        private final Class<?> rawType;
        private final Type[] actualTypeArguments;

        private ParameterizedTypeImpl(@Nullable Type ownerType, Class<?> rawType, Type[] actualTypeArguments) {
            this.ownerType = ownerType;
            this.rawType = rawType;
            this.actualTypeArguments = actualTypeArguments;
        }

        @Override
        public Type[] getActualTypeArguments() {
            return actualTypeArguments.clone();
        }

        @Override
        public Type getRawType() {
            return rawType;
        }

        @Override
        public @Nullable Type getOwnerType() {
            return ownerType;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ParameterizedType that)) {
                return false;
            }
            return Objects.equals(ownerType, that.getOwnerType())
                    && Objects.equals(rawType, that.getRawType())
                    && Arrays.equals(actualTypeArguments, that.getActualTypeArguments());
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(actualTypeArguments)
                    ^ Objects.hashCode(ownerType)
                    ^ Objects.hashCode(rawType);
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder(rawType.getTypeName());
            if (actualTypeArguments.length > 0) {
                sb.append('<');
                for (int i = 0; i < actualTypeArguments.length; i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(actualTypeArguments[i].getTypeName());
                }
                sb.append('>');
            }
            return sb.toString();
        }
    }

    private static final class GenericArrayTypeImpl implements GenericArrayType {
        private final Type componentType;

        private GenericArrayTypeImpl(Type componentType) {
            this.componentType = componentType;
        }

        @Override
        public Type getGenericComponentType() {
            return componentType;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof GenericArrayType that
                    && Objects.equals(componentType, that.getGenericComponentType()));
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(componentType);
        }

        @Override
        public String toString() {
            return componentType.getTypeName() + "[]";
        }
    }

    private static final class WildcardTypeImpl implements WildcardType {
        private final Type[] upperBounds;
        private final Type[] lowerBounds;

        private WildcardTypeImpl(Type[] upperBounds, Type[] lowerBounds) {
            this.upperBounds = upperBounds;
            this.lowerBounds = lowerBounds;
        }

        @Override
        public Type[] getUpperBounds() {
            return upperBounds.clone();
        }

        @Override
        public Type[] getLowerBounds() {
            return lowerBounds.clone();
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof WildcardType that
                    && Arrays.equals(lowerBounds, that.getLowerBounds())
                    && Arrays.equals(upperBounds, that.getUpperBounds()));
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(lowerBounds) ^ Arrays.hashCode(upperBounds);
        }

        @Override
        public String toString() {
            if (lowerBounds.length > 0) {
                return "? super " + lowerBounds[0].getTypeName();
            }
            if (upperBounds.length == 0 || upperBounds[0] == Object.class) {
                return "?";
            }
            return "? extends " + upperBounds[0].getTypeName();
        }
    }
}
