package io.pickleflow.gherkin.model.tag;

import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Shared annotation-composition, {@code @AliasFor} override, and {@link Meta @Meta} schema reader across annotation
 * models (reflection, ClassGraph class files, {@code javax.lang.model} elements, and IDE PSI).
 *
 * @since 0.1.0
 */
public final class TagTypeReader {

    /** Fully qualified name of {@link Meta}. */
    public static final String META = Meta.class.getName();

    /** Fully qualified name of {@code io.pickleflow.annotation.api.AliasFor}. */
    public static final String ALIAS_FOR = "io.pickleflow.annotation.api.AliasFor";

    /** Fully qualified name of {@link Deprecated}. */
    public static final String DEPRECATED = Deprecated.class.getName();

    /** Fully qualified name of {@link Annotation}. */
    public static final String ANNOTATION = Annotation.class.getName();

    private static final Map<String, Class<?>> META_ATTRIBUTE_TYPES = Map.of(
            "value", String.class,
            "aliases", String[].class,
            "targets", MetaTarget[].class,
            "required", MetaTarget[].class,
            "description", String.class,
            "repeatable", boolean.class,
            "deprecatedReason", String.class);

    /**
     * Parsed {@code @AliasFor} metadata on an annotation attribute method.
     *
     * @param targetAnnotation target annotation class name, or empty / {@link #ANNOTATION} for the declaring type
     * @param targetAttribute  target attribute name, or empty to mirror the declaring attribute's own name
     * @since 0.1.0
     */
    public record AliasMeta(String targetAnnotation, String targetAttribute) {

        /**
         * Validates alias components.
         *
         * @throws NullPointerException if a component is {@code null}
         */
        public AliasMeta {
            Objects.requireNonNull(targetAnnotation, "targetAnnotation");
            Objects.requireNonNull(targetAttribute, "targetAttribute");
        }
    }

    /**
     * Declared zero-argument, non-static attribute method of an annotation type.
     *
     * @param name            attribute method name
     * @param description     human-readable description of the member for diagnostics
     * @param rawDefaultValue default value in the model's raw form, or {@code null} when absent
     * @param hasDefault      whether a default value is declared
     * @param aliasFor        {@code @AliasFor} metadata when present, or {@code null}
     * @since 0.1.0
     */
    public record Member(String name, String description, @Nullable Object rawDefaultValue, boolean hasDefault,
                         @Nullable AliasMeta aliasFor) {

        /**
         * Validates non-null metadata fields.
         *
         * @throws NullPointerException if {@code name} or {@code description} is {@code null}
         */
        public Member {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }

    /**
     * Backend adapter over an annotation representation (reflection, class files, compiler elements, or IDE PSI).
     *
     * @param <T> annotation type handle
     * @param <U> annotation usage handle
     * @since 0.1.0
     */
    public interface AnnotationModel<T, U> {

        /**
         * @param type an annotation type
         * @return its binary class name (such as {@code com.acme.Tags$Retry})
         */
        String binaryName(T type);

        /**
         * @param type an annotation type
         * @return its simple name
         */
        String simpleName(T type);

        /**
         * @param type an annotation type
         * @return the annotation usages declared directly on {@code type}
         */
        List<U> directAnnotations(T type);

        /**
         * @param type an annotation type
         * @param fqn  the binary name of the annotation to find
         * @return the annotation usage declared directly on {@code type}, or {@code null}
         */
        default @Nullable U directAnnotation(T type, String fqn) {
            for (U usage : directAnnotations(type)) {
                if (annotationName(usage).equals(fqn)) {
                    return usage;
                }
            }
            return null;
        }

        /**
         * @param usage an annotation usage
         * @return the binary name of its annotation type
         */
        String annotationName(U usage);

        /**
         * @param usage an annotation usage
         * @return its annotation type handle, or {@code null} when unresolved
         */
        @Nullable T annotationType(U usage);

        /**
         * @param usage an annotation usage
         * @return attribute values keyed by attribute name, including declared defaults
         */
        Map<String, Object> annotationValues(U usage);

        /**
         * @param type an annotation type
         * @return its declared attribute members, deterministically ordered
         */
        List<Member> attributes(T type);

        /**
         * @param rawValue a raw attribute value produced by this model
         * @return its plain representation compatible with {@link TagValues}, or {@code null}
         */
        @Nullable Object plainValue(@Nullable Object rawValue);

        /**
         * @param usage an annotation usage that may be a repeatable container annotation (e.g. {@code @Step.List})
         * @return nested annotation usages carried by {@code usage}, or empty when none
         */
        default List<U> repeatedAnnotations(U usage) {
            return List.of();
        }

        /**
         * @param type          the declaring annotation type
         * @param member        the attribute member
         * @param nestedTagType resolver for nested annotation attribute types
         * @return the attribute type, or {@code null} when unreadable in lenient mode
         */
        default @Nullable AttributeType attributeType(T type, Member member,
                                                      Function<T, @Nullable TagType> nestedTagType) {
            throw new UnsupportedOperationException("tag attribute types are not supported by this model");
        }

        /**
         * @param type          the declaring annotation type
         * @param member        the attribute member
         * @param attributeType the resolved attribute type
         * @return the attribute's default value as a plain value, or {@code null}
         */
        default @Nullable Object plainDefaultValue(T type, Member member, AttributeType attributeType) {
            return member.hasDefault() ? plainValue(member.rawDefaultValue()) : null;
        }

        /**
         * @param type an annotation type
         * @return whether {@code type} carries {@code @Deprecated} directly
         */
        default boolean isDirectlyDeprecated(T type) {
            return directAnnotation(type, DEPRECATED) != null;
        }

        /**
         * Validates that an attribute overriding {@code @Meta.<targetMetaAttr>} declares a compatible return type.
         *
         * @param type           the composed annotation type
         * @param member         the overriding attribute member
         * @param targetMetaAttr the overridden {@code @Meta} attribute name
         * @param expectedType   the expected attribute return class on {@code @Meta}
         * @throws IllegalStateException if the attribute type does not match {@code expectedType}
         */
        default void validateMetaOverrideType(T type, Member member, String targetMetaAttr, Class<?> expectedType) {}
    }

    private TagTypeReader() {}

    /**
     * @param fqn an annotation type's binary or qualified name
     * @return whether it belongs to JDK, Jakarta, JetBrains, or JSpecify built-in packages that cannot compose glue/tags
     */
    public static boolean isBuiltIn(String fqn) {
        return fqn.startsWith("java.")
                || fqn.startsWith("jakarta.")
                || fqn.startsWith("org.jetbrains.")
                || fqn.startsWith("org.jspecify.");
    }

    /**
     * @param <T>       annotation type handle
     * @param <U>       annotation usage handle
     * @param model     annotation model adapter
     * @param type      an annotation type
     * @param targetFqn the composed target annotation's binary name
     * @return whether {@code type} carries {@code targetFqn} directly or through composed annotations
     */
    public static <T, U> boolean isCarrier(AnnotationModel<T, U> model, T type, String targetFqn) {
        return depth(model, type, targetFqn, new HashSet<>()) != Integer.MAX_VALUE;
    }

    /**
     * @param <T>   annotation type handle
     * @param <U>   annotation usage handle
     * @param model annotation model adapter
     * @param type  an annotation type
     * @return whether {@code type} carries {@link Meta @Meta}, directly or through composed annotations
     */
    public static <T, U> boolean isMeta(AnnotationModel<T, U> model, T type) {
        return isCarrier(model, type, META);
    }

    /**
     * Resolves the nearest composed attribute map of {@code targetFqn} on {@code type}, applying {@code @AliasFor}
     * overrides along the path.
     *
     * @param <T>       annotation type handle
     * @param <U>       annotation usage handle
     * @param model     annotation model adapter
     * @param type      an annotation type
     * @param targetFqn the composed target annotation's binary name
     * @return the resolved attribute map, or {@code null} when {@code type} does not carry {@code targetFqn}
     */
    public static <T, U> @Nullable Map<String, Object> resolveComposed(AnnotationModel<T, U> model,
                                                                       T type,
                                                                       String targetFqn) {
        return resolveComposed(model, type, targetFqn, new HashSet<>(), false);
    }

    /**
     * Resolves the {@link Meta @Meta} attribute values of {@code type} strictly (validating {@code @AliasFor} targets
     * and return types).
     *
     * @param <T>   annotation type handle
     * @param <U>   annotation usage handle
     * @param model annotation model adapter
     * @param type  an annotation type
     * @return the resolved {@code @Meta} attributes, or {@code null} when {@code type} carries no {@code @Meta}
     */
    public static <T, U> @Nullable Map<String, Object> meta(AnnotationModel<T, U> model, T type) {
        return resolveComposed(model, type, META, new HashSet<>(), true);
    }

    /**
     * Collects resolved attribute bindings of {@code targetFqn} carried by {@code usage}, whether {@code usage} is
     * {@code targetFqn} itself, a composed carrier annotation, or a repeatable container holding them.
     *
     * @param <T>       annotation type handle
     * @param <U>       annotation usage handle
     * @param model     annotation model adapter
     * @param usage     an annotation usage
     * @param targetFqn the target annotation's binary name (such as {@code @Step} or {@code @Around})
     * @param bindings  destination list for collected attribute maps
     */
    public static <T, U> void collectBindings(AnnotationModel<T, U> model,
                                              U usage,
                                              String targetFqn,
                                              List<Map<String, Object>> bindings) {
        if (model.annotationName(usage).equals(targetFqn)) {
            bindings.add(model.annotationValues(usage));
            return;
        }
        T usageType = model.annotationType(usage);
        if (usageType != null && !isBuiltIn(model.binaryName(usageType))
                && isCarrier(model, usageType, targetFqn)) {
            Map<String, Object> composed = resolveComposed(model, usageType, targetFqn, new HashSet<>(), false);
            if (composed != null) {
                bindings.add(override(model, composed, usageType, usage, targetFqn, false));
            }
            return;
        }
        for (U nested : model.repeatedAnnotations(usage)) {
            if (model.annotationName(nested).equals(targetFqn)) {
                collectBindings(model, nested, targetFqn, bindings);
            } else {
                T nestedType = model.annotationType(nested);
                if (nestedType != null && !isBuiltIn(model.binaryName(nestedType))
                        && isCarrier(model, nestedType, targetFqn)) {
                    collectBindings(model, nested, targetFqn, bindings);
                }
            }
        }
    }

    /**
     * Collects every usage of {@code targetFqn} carried by {@code usage}, either directly or meta-declared on its
     * annotation type hierarchy.
     *
     * @param <T>       annotation type handle
     * @param <U>       annotation usage handle
     * @param model     annotation model adapter
     * @param usage     an annotation usage
     * @param targetFqn the target annotation's binary name (such as {@code @Where})
     * @param found     destination list for discovered target annotation usages
     */
    public static <T, U> void collectTargetAnnotations(AnnotationModel<T, U> model,
                                                       U usage,
                                                       String targetFqn,
                                                       List<U> found) {
        collectTargetAnnotations(model, usage, targetFqn, found, new HashSet<>());
    }

    private static <T, U> void collectTargetAnnotations(AnnotationModel<T, U> model,
                                                        U usage,
                                                        String targetFqn,
                                                        List<U> found,
                                                        Set<String> visiting) {
        if (model.annotationName(usage).equals(targetFqn)) {
            found.add(usage);
            return;
        }
        T type = model.annotationType(usage);
        if (type == null || isBuiltIn(model.binaryName(type)) || !visiting.add(model.binaryName(type))) {
            return;
        }
        for (U carried : model.directAnnotations(type)) {
            collectTargetAnnotations(model, carried, targetFqn, found, visiting);
        }
    }

    private static <T, U> @Nullable Map<String, Object> resolveComposed(AnnotationModel<T, U> model,
                                                                        T type,
                                                                        String targetFqn,
                                                                        Set<String> visiting,
                                                                        boolean validateMeta) {
        U direct = model.directAnnotation(type, targetFqn);
        if (direct != null) {
            return model.annotationValues(direct);
        }
        String name = model.binaryName(type);
        if (!visiting.add(name)) {
            return null;
        }
        try {
            Map<String, Object> nearest = null;
            int nearestDepth = Integer.MAX_VALUE;
            for (U carrier : model.directAnnotations(type)) {
                if (isBuiltIn(model.annotationName(carrier))) {
                    continue;
                }
                T carrierType = model.annotationType(carrier);
                if (carrierType == null) {
                    continue;
                }
                int hopDepth = depth(model, carrierType, targetFqn, visiting);
                if (hopDepth < nearestDepth) {
                    Map<String, Object> inherited = resolveComposed(
                            model, carrierType, targetFqn, visiting, validateMeta);
                    if (inherited != null) {
                        nearestDepth = hopDepth;
                        nearest = override(model, inherited, carrierType, carrier, targetFqn, validateMeta);
                    }
                }
            }
            return nearest;
        } finally {
            visiting.remove(name);
        }
    }

    /** Meta-annotation hops from {@code type} to {@code targetFqn}; {@code MAX_VALUE} when there is none. */
    private static <T, U> int depth(AnnotationModel<T, U> model, T type, String targetFqn, Set<String> visiting) {
        if (model.directAnnotation(type, targetFqn) != null) {
            return 0;
        }
        String name = model.binaryName(type);
        if (!visiting.add(name)) {
            return Integer.MAX_VALUE;
        }
        try {
            int best = Integer.MAX_VALUE;
            for (U carrier : model.directAnnotations(type)) {
                if (isBuiltIn(model.annotationName(carrier))) {
                    continue;
                }
                T carrierType = model.annotationType(carrier);
                if (carrierType != null) {
                    int below = depth(model, carrierType, targetFqn, visiting);
                    if (below != Integer.MAX_VALUE) {
                        best = Math.min(best, below + 1);
                    }
                }
            }
            return best;
        } finally {
            visiting.remove(name);
        }
    }

    /** Applies the {@code @AliasFor(annotation = targetFqn)} attributes of a composed annotation's use. */
    private static <T, U> Map<String, Object> override(AnnotationModel<T, U> model,
                                                       Map<String, Object> base,
                                                       T composed,
                                                       U use,
                                                       String targetFqn,
                                                       boolean validateMeta) {
        Map<String, Object> result = new LinkedHashMap<>(base);
        Map<String, Object> given = model.annotationValues(use);
        for (Member member : model.attributes(composed)) {
            AliasMeta alias = member.aliasFor();
            if (alias == null || !targetFqn.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            if (validateMeta && META.equals(targetFqn)) {
                Class<?> expectedType = META_ATTRIBUTE_TYPES.get(target);
                if (expectedType == null) {
                    throw new IllegalStateException("@AliasFor on " + member.description()
                            + " references unknown attribute '" + target + "' of @" + META);
                }
                model.validateMetaOverrideType(composed, member, target, expectedType);
            }
            if (given.containsKey(member.name())) {
                Object value = given.get(member.name());
                if (!member.hasDefault() || !Objects.deepEquals(value, member.rawDefaultValue())) {
                    result.put(target, value);
                }
            }
        }
        return result;
    }

    /**
     * Returns the attributes of {@code type} that mirror {@code name} through intra-annotation {@code @AliasFor},
     * in either direction.
     *
     * @param <T>     annotation type handle
     * @param <U>     annotation usage handle
     * @param model   annotation model adapter
     * @param type    an annotation type
     * @param members the type's declared attribute members
     * @param name    the attribute name
     * @return sorted alias attribute names, excluding {@code name}
     */
    public static <T, U> List<String> aliases(AnnotationModel<T, U> model, T type, List<Member> members, String name) {
        String typeBinaryName = model.binaryName(type);
        Set<String> aliases = new LinkedHashSet<>();
        for (Member member : members) {
            AliasMeta alias = member.aliasFor();
            if (alias == null) {
                continue;
            }
            String targetAnnotation = alias.targetAnnotation();
            boolean intra = targetAnnotation.isEmpty()
                    || ANNOTATION.equals(targetAnnotation)
                    || typeBinaryName.equals(targetAnnotation);
            if (!intra) {
                continue;
            }
            String partner = alias.targetAttribute();
            if (member.name().equals(name)) {
                aliases.add(partner);
            } else if (partner.equals(name)) {
                aliases.add(member.name());
            }
        }
        aliases.remove(name);
        aliases.remove("");
        return aliases.stream().sorted().toList();
    }

    /**
     * Reads a {@link TagType} strictly from {@code type}, throwing when {@code @Meta} overrides or attributes are invalid.
     *
     * @param <T>           annotation type handle
     * @param <U>           annotation usage handle
     * @param model         annotation model adapter
     * @param type          an annotation type
     * @param nestedTagType resolver for nested annotation attribute types
     * @return the tag type schema
     */
    public static <T, U> TagType read(AnnotationModel<T, U> model,
                                      T type,
                                      Function<T, @Nullable TagType> nestedTagType) {
        Map<String, Object> meta = resolveComposed(model, type, META, new HashSet<>(), true);
        return Objects.requireNonNull(buildTagType(model, type, meta, nestedTagType, false), "tagType");
    }

    /**
     * Reads a {@link TagType} leniently for live IDE PSI editing, ignoring incomplete enum literals, unsupported
     * attribute types while typing, or invalid {@code @Meta} constraints.
     *
     * @param <T>           annotation type handle
     * @param <U>           annotation usage handle
     * @param model         annotation model adapter
     * @param type          an annotation type
     * @param nestedTagType resolver for nested annotation attribute types
     * @return the tag type schema, or {@code null} if the annotation cannot form a valid {@link TagType} yet
     */
    public static <T, U> @Nullable TagType readLenient(AnnotationModel<T, U> model,
                                                       T type,
                                                       Function<T, @Nullable TagType> nestedTagType) {
        Map<String, Object> meta = resolveComposed(model, type, META, new HashSet<>(), false);
        return buildTagType(model, type, meta, nestedTagType, true);
    }

    private static <T, U> @Nullable TagType buildTagType(AnnotationModel<T, U> model,
                                                         T type,
                                                         @Nullable Map<String, Object> meta,
                                                         Function<T, @Nullable TagType> nestedTagType,
                                                         boolean lenient) {
        String value = meta != null && meta.get("value") instanceof String s ? s : "";
        String name = value.isBlank() ? model.simpleName(type) : value.strip();
        if (lenient && name.isBlank()) {
            return null;
        }
        List<String> aliases = new ArrayList<>();
        if (meta != null) {
            Object rawAliases = model.plainValue(meta.get("aliases"));
            if (rawAliases instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String alias && !alias.isBlank()) {
                        aliases.add(alias.strip());
                    }
                }
            } else if (rawAliases instanceof String alias && !alias.isBlank()) {
                aliases.add(alias.strip());
            }
        }
        Object rawTargets = meta != null ? meta.get("targets") : null;
        List<MetaTarget> targets = rawTargets != null
                ? metaTargets(model, rawTargets, lenient)
                : List.of(MetaTarget.values());
        Object rawRequired = meta != null ? meta.get("required") : null;
        List<MetaTarget> required = rawRequired != null ? metaTargets(model, rawRequired, lenient) : List.of();
        List<Member> members = model.attributes(type);
        List<TagAttribute> attributes = new ArrayList<>(members.size());
        for (Member member : members) {
            AttributeType attrType = model.attributeType(type, member, nestedTagType);
            if (attrType == null) {
                if (lenient) {
                    continue;
                }
                throw new IllegalArgumentException("unsupported attribute type on " + member.description());
            }
            Object defaultValue = member.hasDefault() ? model.plainDefaultValue(type, member, attrType) : null;
            if (defaultValue != null && attrType.array() && !(defaultValue instanceof List<?>)) {
                defaultValue = List.of(defaultValue);
            }
            attributes.add(new TagAttribute(member.name(), attrType, defaultValue,
                    aliases(model, type, members, member.name())));
        }
        String deprecatedReason = meta != null && meta.get("deprecatedReason") instanceof String s ? s : "";
        if (deprecatedReason.isEmpty() && model.isDirectlyDeprecated(type)) {
            deprecatedReason = "Deprecated";
        }
        String description = meta != null && meta.get("description") instanceof String s ? s : "";
        boolean repeatable = meta != null && Boolean.TRUE.equals(meta.get("repeatable"));
        if (!lenient) {
            return new TagType(model.binaryName(type), name, aliases, description, targets, repeatable,
                    deprecatedReason, attributes, required);
        }
        try {
            return new TagType(model.binaryName(type), name, aliases, description, targets, repeatable,
                    deprecatedReason, attributes, required);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** The {@link MetaTarget} constants a {@code MetaTarget[]} attribute value names. */
    private static <T, U> List<MetaTarget> metaTargets(AnnotationModel<T, U> model, Object raw, boolean lenient) {
        List<MetaTarget> targets = new ArrayList<>();
        Object plain = model.plainValue(raw);
        if (plain instanceof List<?> list) {
            for (Object item : list) {
                addMetaTarget(item, targets, lenient);
            }
        } else {
            addMetaTarget(plain, targets, lenient);
        }
        return targets;
    }

    private static void addMetaTarget(@Nullable Object item, List<MetaTarget> targets, boolean lenient) {
        if (!(item instanceof String enumName)) {
            return;
        }
        if (!lenient) {
            targets.add(MetaTarget.valueOf(enumName));
            return;
        }
        try {
            targets.add(MetaTarget.valueOf(enumName));
        } catch (IllegalArgumentException ignored) {
            // ignore unknown enum literal while user is typing
        }
    }
}
