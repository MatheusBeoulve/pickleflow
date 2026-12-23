package io.github.pickleflow.annotation.api;

import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Traverses composed annotations, resolves nearest meta-annotation attribute inheritance with {@code @AliasFor}
 * overrides, unpacks repeatable containers, and discovers intra-annotation aliases across any {@link AnnotationModel}.
 *
 * @since 0.1.0
 */
public final class ComposedAnnotations {

    /** Fully qualified name of {@code io.github.pickleflow.annotation.api.AliasFor}. */
    public static final String ALIAS_FOR = "io.github.pickleflow.annotation.api.AliasFor";

    /** Fully qualified name of {@link Deprecated}. */
    public static final String DEPRECATED = Deprecated.class.getName();

    /** Fully qualified name of {@link Annotation}. */
    public static final String ANNOTATION = Annotation.class.getName();

    /**
     * Callback invoked when an {@code @AliasFor(annotation = ...)} attribute on a composed annotation overrides an
     * inherited attribute of the target annotation.
     *
     * @param <T> annotation type handle
     * @since 0.1.0
     */
    @FunctionalInterface
    public interface OverrideValidator<T> {

        /**
         * Validates that {@code member} on {@code composed} may override {@code targetAttribute}.
         *
         * @param composed        the composed annotation type
         * @param member          the overriding attribute member
         * @param targetAttribute the target attribute name
         */
        void validate(T composed, AnnotationModel.Member member, String targetAttribute);
    }

    private ComposedAnnotations() {}

    /**
     * @param fqn an annotation type's binary or qualified name
     * @return whether it belongs to JDK, Jakarta, JetBrains, or JSpecify built-in packages that cannot compose tags or
     *         glue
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
        return resolveComposed(model, type, targetFqn, null);
    }

    /**
     * Resolves the nearest composed attribute map of {@code targetFqn} on {@code type}, applying {@code @AliasFor}
     * overrides along the path and optionally validating each override via {@code validator}.
     *
     * @param <T>       annotation type handle
     * @param <U>       annotation usage handle
     * @param model     annotation model adapter
     * @param type      an annotation type
     * @param targetFqn the composed target annotation's binary name
     * @param validator optional callback validating each {@code @AliasFor} override, or {@code null}
     * @return the resolved attribute map, or {@code null} when {@code type} does not carry {@code targetFqn}
     */
    public static <T, U> @Nullable Map<String, Object> resolveComposed(AnnotationModel<T, U> model,
                                                                       T type,
                                                                       String targetFqn,
                                                                       @Nullable OverrideValidator<T> validator) {
        return resolveComposed(model, type, targetFqn, new HashSet<>(), validator);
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
            Map<String, Object> composed = resolveComposed(model, usageType, targetFqn, new HashSet<>(), null);
            if (composed != null) {
                bindings.add(override(model, composed, usageType, usage, targetFqn, null));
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
                                                                        @Nullable OverrideValidator<T> validator) {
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
                            model, carrierType, targetFqn, visiting, validator);
                    if (inherited != null) {
                        nearestDepth = hopDepth;
                        nearest = override(model, inherited, carrierType, carrier, targetFqn, validator);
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
                                                       @Nullable OverrideValidator<T> validator) {
        Map<String, Object> result = new LinkedHashMap<>(base);
        Map<String, Object> given = model.annotationValues(use);
        for (AnnotationModel.Member member : model.attributes(composed)) {
            AnnotationModel.AliasMeta alias = member.aliasFor();
            if (alias == null || !targetFqn.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            if (validator != null) {
                validator.validate(composed, member, target);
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
    public static <T, U> List<String> aliases(AnnotationModel<T, U> model,
                                              T type,
                                              List<AnnotationModel.Member> members,
                                              String name) {
        String typeBinaryName = model.binaryName(type);
        Set<String> aliases = new LinkedHashSet<>();
        for (AnnotationModel.Member member : members) {
            AnnotationModel.AliasMeta alias = member.aliasFor();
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
}
