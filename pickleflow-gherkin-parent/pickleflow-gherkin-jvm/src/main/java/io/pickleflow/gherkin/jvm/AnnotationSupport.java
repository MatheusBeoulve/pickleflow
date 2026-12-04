package io.pickleflow.gherkin.jvm;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.tag.Meta;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The annotation reflection the tag types need: the attributes an annotation type declares, the {@link Meta @Meta}
 * values it carries (its own, else the nearest composed annotation's with its {@link AliasFor @AliasFor} overrides,
 * as {@link ClassFileTagTypes} reads them from class files), and instances synthesized from attribute values.
 */
final class AnnotationSupport {

    /** Annotations that are never meta-annotation carriers. */
    private static final Set<Class<? extends Annotation>> NOT_CARRIERS =
            Set.of(Deprecated.class, FunctionalInterface.class, SafeVarargs.class);

    /** One attribute of an annotation type. */
    record Attribute(String name, Class<?> type, @Nullable Object defaultValue, Method accessor) {}

    private static final ClassValue<List<Attribute>> ATTRIBUTES = new ClassValue<>() {
        @Override
        protected List<Attribute> computeValue(Class<?> type) {
            List<Method> methods = new ArrayList<>();
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() == 0 && !method.isSynthetic()
                        && !Modifier.isStatic(method.getModifiers())) {
                    methods.add(method);
                }
            }
            methods.sort(Comparator.comparing(Method::getName));
            List<Attribute> attributes = new ArrayList<>();
            for (Method method : methods) {
                method.trySetAccessible();
                attributes.add(new Attribute(method.getName(), method.getReturnType(), method.getDefaultValue(),
                        method));
            }
            return List.copyOf(attributes);
        }
    };

    private AnnotationSupport() {}

    /** The attributes {@code type} declares, by name. */
    static List<Attribute> attributes(Class<? extends Annotation> type) {
        return ATTRIBUTES.get(type);
    }

    static @Nullable Attribute attribute(Class<? extends Annotation> type, String name) {
        for (Attribute attribute : attributes(type)) {
            if (attribute.name().equals(name)) {
                return attribute;
            }
        }
        return null;
    }

    /** The attribute values of {@code annotation}, by name. */
    static Map<String, Object> toMap(Annotation annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Attribute attribute : attributes(annotation.annotationType())) {
            values.put(attribute.name(), read(attribute, annotation));
        }
        return values;
    }

    /** Whether {@code type} carries {@code @Meta}, directly or through composed annotations. */
    static boolean isMeta(Class<? extends Annotation> type) {
        return depth(type, new HashSet<>()) != Integer.MAX_VALUE;
    }

    /**
     * The {@code @Meta} values of {@code type}: its own, else the nearest composed annotation's with the
     * {@code @AliasFor(annotation = Meta.class)} attributes of that annotation's use applied; {@code null} when it
     * carries none.
     */
    static @Nullable Map<String, Object> meta(Class<? extends Annotation> type) {
        return meta(type, new HashSet<>());
    }

    private static @Nullable Map<String, Object> meta(Class<? extends Annotation> type,
                                                      Set<Class<?>> visiting) {
        Meta direct = type.getDeclaredAnnotation(Meta.class);
        if (direct != null) {
            return toMap(direct);
        }
        if (!visiting.add(type)) {
            return null;
        }
        Map<String, Object> nearest = null;
        int nearestDepth = Integer.MAX_VALUE;
        for (Annotation carrier : type.getDeclaredAnnotations()) {
            Class<? extends Annotation> carrierType = carrier.annotationType();
            if (isBuiltIn(carrierType)) {
                continue;
            }
            int depth = depth(carrierType, new HashSet<>(visiting));
            if (depth < nearestDepth) {
                Map<String, Object> merged = meta(carrierType, new HashSet<>(visiting));
                if (merged != null) {
                    nearestDepth = depth;
                    nearest = override(merged, carrier);
                }
            }
        }
        return nearest;
    }

    private static int depth(Class<? extends Annotation> type, Set<Class<?>> visiting) {
        if (type.isAnnotationPresent(Meta.class)) {
            return 0;
        }
        if (!visiting.add(type)) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (Annotation carrier : type.getDeclaredAnnotations()) {
            Class<? extends Annotation> carrierType = carrier.annotationType();
            if (!isBuiltIn(carrierType)) {
                int below = depth(carrierType, visiting);
                if (below != Integer.MAX_VALUE) {
                    best = Math.min(best, below + 1);
                }
            }
        }
        return best;
    }

    private static Map<String, Object> override(Map<String, Object> meta, Annotation use) {
        Map<String, Object> result = new LinkedHashMap<>(meta);
        for (Attribute attribute : attributes(use.annotationType())) {
            AliasFor alias = attribute.accessor().getAnnotation(AliasFor.class);
            if (alias == null || alias.annotation() != Meta.class) {
                continue;
            }
            String target = alias.attribute().isEmpty() ? attribute.name() : alias.attribute();
            Attribute metaAttribute = attribute(Meta.class, target);
            if (metaAttribute == null) {
                throw new IllegalStateException("@AliasFor on " + attribute.accessor()
                        + " references unknown attribute '" + target + "' of @" + Meta.class.getName());
            }
            if (metaAttribute.type() != attribute.type()) {
                throw new IllegalStateException("@AliasFor on " + attribute.accessor() + " must return "
                        + metaAttribute.type().getName() + " to override @Meta." + target);
            }
            Object value = read(attribute, use);
            if (attribute.defaultValue() == null || !Objects.deepEquals(value, attribute.defaultValue())) {
                result.put(target, value);
            }
        }
        return result;
    }

    private static boolean isBuiltIn(Class<? extends Annotation> type) {
        return type.getName().startsWith("java.lang.annotation.") || NOT_CARRIERS.contains(type);
    }

    /**
     * An instance of {@code type} holding {@code values}, the attributes not given at their defaults, and aliases
     * within the type ({@code @AliasFor} naming no other annotation) resolved to the value given for any of them.
     *
     * @throws IllegalArgumentException if an attribute is unknown, missing, or of the wrong type, or aliases conflict
     */
    static <A extends Annotation> A synthesize(Class<A> type, Map<String, ?> values) {
        List<Attribute> attributes = attributes(type);
        for (String name : values.keySet()) {
            if (attribute(type, name) == null) {
                throw new IllegalArgumentException("@" + type.getSimpleName() + " has no attribute '" + name + "'");
            }
        }
        Map<String, Object> resolved = new LinkedHashMap<>();
        for (Attribute attribute : attributes) {
            Object given = values.get(attribute.name());
            if (given != null) {
                if (!box(attribute.type()).isInstance(given)) {
                    throw new IllegalArgumentException("Attribute '" + attribute.name() + "' of @"
                            + type.getSimpleName() + " requires " + attribute.type().getName() + " but got "
                            + given.getClass().getName());
                }
                resolved.put(attribute.name(), given);
            }
        }
        for (Attribute attribute : attributes) {
            AliasFor alias = attribute.accessor().getAnnotation(AliasFor.class);
            if (alias == null || (alias.annotation() != Annotation.class && alias.annotation() != type)) {
                continue;
            }
            Attribute partner = attribute(type, alias.attribute());
            if (partner == null || partner.type() != attribute.type()) {
                throw new IllegalArgumentException("@AliasFor on " + attribute.accessor()
                        + " must name an attribute of the same type");
            }
            Object mine = resolved.get(attribute.name());
            Object theirs = resolved.get(partner.name());
            if (mine != null && theirs != null && !Objects.deepEquals(mine, theirs)) {
                throw new IllegalArgumentException("Attributes '" + attribute.name() + "' and '" + partner.name()
                        + "' of @" + type.getSimpleName() + " are aliases of each other but declare different values");
            }
            if (mine == null && theirs != null) {
                resolved.put(attribute.name(), theirs);
            } else if (theirs == null && mine != null) {
                resolved.put(partner.name(), mine);
            }
        }
        Map<String, Object> ordered = new LinkedHashMap<>();
        for (Attribute attribute : attributes) {
            Object value = resolved.containsKey(attribute.name()) ? resolved.get(attribute.name())
                    : attribute.defaultValue();
            if (value == null) {
                throw new IllegalArgumentException("@" + type.getSimpleName() + " is missing required attribute '"
                        + attribute.name() + "'");
            }
            ordered.put(attribute.name(), value);
        }
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                new Synthesized(type, Map.copyOf(ordered))));
    }

    private static Object read(Attribute attribute, Annotation annotation) {
        try {
            return attribute.accessor().invoke(annotation);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Cannot read " + attribute.accessor(),
                    e.getCause() != null ? e.getCause() : e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot access " + attribute.accessor(), e);
        }
    }

    private static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        return Array.get(Array.newInstance(type, 1), 0).getClass();
    }

    private static Object copy(Object value) {
        if (!value.getClass().isArray()) {
            return value;
        }
        int length = Array.getLength(value);
        Object copy = Array.newInstance(value.getClass().getComponentType(), length);
        System.arraycopy(value, 0, copy, 0, length);
        return copy;
    }

    /** An annotation instance honouring the {@link Annotation} contract. */
    private record Synthesized(Class<? extends Annotation> type, Map<String, Object> values)
            implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object @Nullable [] args) {
            String name = method.getName();
            if (args != null && args.length == 1 && name.equals("equals")) {
                return equalTo(args[0]);
            }
            if (args != null && args.length > 0) {
                throw new UnsupportedOperationException(method.toString());
            }
            return switch (name) {
                case "annotationType" -> type;
                case "hashCode" -> hash();
                case "toString" -> text();
                default -> {
                    Object value = values.get(name);
                    if (value == null) {
                        throw new UnsupportedOperationException(method.toString());
                    }
                    yield copy(value);
                }
            };
        }

        private boolean equalTo(@Nullable Object other) {
            if (!type.isInstance(other)) {
                return false;
            }
            Annotation annotation = (Annotation) Objects.requireNonNull(other);
            for (Attribute attribute : attributes(type)) {
                if (!Objects.deepEquals(values.get(attribute.name()), read(attribute, annotation))) {
                    return false;
                }
            }
            return true;
        }

        private int hash() {
            int hash = 0;
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                Object value = entry.getValue();
                int valueHash = value.getClass().isArray()
                        ? Arrays.deepHashCode(new Object[] {value}) - 31 : value.hashCode();
                hash += (127 * entry.getKey().hashCode()) ^ valueHash;
            }
            return hash;
        }

        private String text() {
            StringBuilder text = new StringBuilder("@").append(type.getName()).append('(');
            String separator = "";
            for (Attribute attribute : attributes(type)) {
                Object value = Objects.requireNonNull(values.get(attribute.name()));
                text.append(separator).append(attribute.name()).append('=').append(
                        value.getClass().isArray() ? arrayText(value) : value);
                separator = ", ";
            }
            return text.append(')').toString();
        }

        private static String arrayText(Object array) {
            String text = Arrays.deepToString(new Object[] {array});
            return text.substring(1, text.length() - 1);
        }
    }
}
