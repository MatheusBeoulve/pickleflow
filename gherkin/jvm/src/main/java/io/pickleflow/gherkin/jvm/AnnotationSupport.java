package io.pickleflow.gherkin.jvm;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * The annotation reflection the tag types need: the attributes an annotation type declares, the {@link Meta @Meta}
 * values it carries (its own, else the nearest composed annotation's with its {@link AliasFor @AliasFor} overrides,
 * as {@link ClassFileTagTypes} reads them from class files), and instances synthesized from attribute values.
 */
final class AnnotationSupport {

    /** Reflection backend for {@link TagTypeReader}. */
    static final TagTypeReader.TagAnnotationModel<Class<? extends Annotation>, Annotation> REFLECTION_MODEL =
            new TagTypeReader.TagAnnotationModel<>() {
                @Override
                public String binaryName(Class<? extends Annotation> type) {
                    return type.getName();
                }

                @Override
                public String simpleName(Class<? extends Annotation> type) {
                    return type.getSimpleName();
                }

                @Override
                public List<Annotation> directAnnotations(Class<? extends Annotation> type) {
                    return List.of(type.getDeclaredAnnotations());
                }

                @Override
                @SuppressWarnings("unchecked")
                public @Nullable Annotation directAnnotation(Class<? extends Annotation> type, String fqn) {
                    try {
                        Class<? extends Annotation> annClass = (Class<? extends Annotation>) Class.forName(
                                fqn, false, type.getClassLoader());
                        return type.getDeclaredAnnotation(annClass);
                    } catch (ClassNotFoundException | ClassCastException e) {
                        return null;
                    }
                }

                @Override
                public String annotationName(Annotation usage) {
                    return usage.annotationType().getName();
                }

                @Override
                public Class<? extends Annotation> annotationType(Annotation usage) {
                    return usage.annotationType();
                }

                @Override
                public Map<String, Object> annotationValues(Annotation usage) {
                    return toMap(usage);
                }

                @Override
                public List<AnnotationModel.Member> attributes(Class<? extends Annotation> type) {
                    List<Attribute> attrs = AnnotationSupport.attributes(type);
                    List<AnnotationModel.Member> members = new ArrayList<>(attrs.size());
                    for (Attribute attr : attrs) {
                        AliasFor alias = attr.accessor().getAnnotation(AliasFor.class);
                        AnnotationModel.AliasMeta aliasMeta = alias != null
                                ? new AnnotationModel.AliasMeta(alias.annotation().getName(), alias.attribute())
                                : null;
                        Object def = attr.defaultValue();
                        members.add(new AnnotationModel.Member(attr.name(), attr.accessor().toString(),
                                def, def != null, aliasMeta));
                    }
                    return members;
                }

                @Override
                public AttributeType attributeType(Class<? extends Annotation> type,
                                                   AnnotationModel.Member member,
                                                   Function<Class<? extends Annotation>, @Nullable TagType> nestedTagType) {
                    Attribute attr = Objects.requireNonNull(attribute(type, member.name()), member.name());
                    return TagTypes.attributeType(attr.type());
                }

                @Override
                public @Nullable Object plainValue(@Nullable Object rawValue) {
                    return TagTypes.plain(rawValue);
                }

                @Override
                public boolean isDirectlyDeprecated(Class<? extends Annotation> type) {
                    return type.isAnnotationPresent(Deprecated.class);
                }

                @Override
                public void validateMetaOverrideType(Class<? extends Annotation> type,
                                                     AnnotationModel.Member member,
                                                     String targetMetaAttr,
                                                     Class<?> expectedType) {
                    Attribute attr = Objects.requireNonNull(attribute(type, member.name()), member.name());
                    if (attr.type() != expectedType) {
                        throw new IllegalStateException("@AliasFor on " + member.description() + " must return "
                                + expectedType.getName() + " to override @Meta." + targetMetaAttr);
                    }
                }
            };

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
        return TagTypeReader.isMeta(REFLECTION_MODEL, type);
    }

    /**
     * The {@code @Meta} values of {@code type}: its own, else the nearest composed annotation's with the
     * {@code @AliasFor(annotation = Meta.class)} attributes of that annotation's use applied; {@code null} when it
     * carries none.
     */
    static @Nullable Map<String, Object> meta(Class<? extends Annotation> type) {
        return TagTypeReader.meta(REFLECTION_MODEL, type);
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
        return switch (value) {
            case Object[] array -> array.clone();
            case boolean[] array -> array.clone();
            case byte[] array -> array.clone();
            case short[] array -> array.clone();
            case char[] array -> array.clone();
            case int[] array -> array.clone();
            case long[] array -> array.clone();
            case float[] array -> array.clone();
            case double[] array -> array.clone();
            default -> value;
        };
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
