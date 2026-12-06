package io.pickleflow.gherkin.jvm;

import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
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
 * Shared {@link Meta @Meta} + {@link AliasFor @AliasFor} resolution algorithm for both reflection ({@link TagTypes},
 * {@link AnnotationSupport}) and class-file scanning ({@link ClassFileTagTypes}).
 */
final class TagTypeReader {

    static final String META = Meta.class.getName();
    static final String ALIAS_FOR = AliasFor.class.getName();
    static final String DEPRECATED = Deprecated.class.getName();
    static final String ANNOTATION = Annotation.class.getName();
    static final Set<String> NOT_CARRIERS = Set.of(
            DEPRECATED,
            FunctionalInterface.class.getName(),
            SafeVarargs.class.getName());

    /** Parsed {@link AliasFor @AliasFor} metadata on an annotation attribute method. */
    record AliasMeta(String targetAnnotation, String targetAttribute) {}

    /** Declared 0-arg non-static attribute method of an annotation type. */
    record Member(String name, String description, @Nullable Object rawDefaultValue, boolean hasDefault,
                  @Nullable AliasMeta aliasFor) {}

    /**
     * Backend adapter over an annotation representation (Java reflection or ClassGraph class files).
     *
     * @param <T> annotation type handle
     * @param <U> annotation usage handle
     */
    interface AnnotationModel<T, U> {

        String binaryName(T type);

        String simpleName(T type);

        List<U> directAnnotations(T type);

        @Nullable U directAnnotation(T type, String fqn);

        String annotationName(U usage);

        @Nullable T annotationType(U usage);

        Map<String, Object> annotationValues(U usage);

        List<Member> attributes(T type);

        AttributeType attributeType(T type, Member member, Function<T, TagType> nestedTagType);

        @Nullable Object plainValue(@Nullable Object rawValue);

        boolean isDirectlyDeprecated(T type);

        void validateMetaOverrideType(T type, Member member, String targetMetaAttr, Class<?> expectedType);
    }

    private TagTypeReader() {}

    static boolean isBuiltIn(String fqn) {
        return fqn.startsWith("java.lang.annotation.") || NOT_CARRIERS.contains(fqn);
    }

    static <T, U> boolean isMeta(AnnotationModel<T, U> model, T type) {
        return depth(model, type, new HashSet<>()) != Integer.MAX_VALUE;
    }

    static <T, U> @Nullable Map<String, Object> meta(AnnotationModel<T, U> model, T type) {
        return meta(model, type, new HashSet<>());
    }

    private static <T, U> @Nullable Map<String, Object> meta(AnnotationModel<T, U> model, T type,
                                                             Set<String> visiting) {
        U direct = model.directAnnotation(type, META);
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
                int hopDepth = depth(model, carrierType, visiting);
                if (hopDepth < nearestDepth) {
                    Map<String, Object> inherited = meta(model, carrierType, visiting);
                    if (inherited != null) {
                        nearestDepth = hopDepth;
                        nearest = override(model, inherited, carrierType, carrier);
                    }
                }
            }
            return nearest;
        } finally {
            visiting.remove(name);
        }
    }

    /** Meta-annotation hops from {@code type} to a {@code @Meta}; {@code MAX_VALUE} when there is none. */
    private static <T, U> int depth(AnnotationModel<T, U> model, T type, Set<String> visiting) {
        if (model.directAnnotation(type, META) != null) {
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
                    int below = depth(model, carrierType, visiting);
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

    /** Applies the {@code @AliasFor(annotation = Meta.class)} attributes of a composed annotation's use. */
    private static <T, U> Map<String, Object> override(AnnotationModel<T, U> model,
                                                       Map<String, Object> meta,
                                                       T composed,
                                                       U use) {
        Map<String, Object> result = new LinkedHashMap<>(meta);
        Map<String, Object> given = model.annotationValues(use);
        for (Member member : model.attributes(composed)) {
            AliasMeta alias = member.aliasFor();
            if (alias == null || !META.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            AnnotationSupport.Attribute metaAttribute = AnnotationSupport.attribute(Meta.class, target);
            if (metaAttribute == null) {
                throw new IllegalStateException("@AliasFor on " + member.description()
                        + " references unknown attribute '" + target + "' of @" + META);
            }
            model.validateMetaOverrideType(composed, member, target, metaAttribute.type());
            if (given.containsKey(member.name())) {
                Object value = given.get(member.name());
                if (!member.hasDefault() || !Objects.deepEquals(value, member.rawDefaultValue())) {
                    result.put(target, value);
                }
            }
        }
        return result;
    }

    /** The attributes of {@code type} that mirror {@code name} through intra-annotation {@code @AliasFor}, either way. */
    static <T, U> List<String> aliases(AnnotationModel<T, U> model, T type, List<Member> members, String name) {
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

    static <T, U> TagType read(AnnotationModel<T, U> model, T type, Function<T, TagType> nestedTagType) {
        Map<String, Object> meta = meta(model, type);
        String value = meta != null && meta.get("value") instanceof String s ? s : "";
        String name = value.isBlank() ? model.simpleName(type) : value.strip();
        List<String> aliases = new ArrayList<>();
        if (meta != null) {
            Object rawAliases = model.plainValue(meta.get("aliases"));
            if (rawAliases instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String alias && !alias.isBlank()) {
                        aliases.add(alias.strip());
                    }
                }
            }
        }
        Object rawTargets = meta != null ? meta.get("targets") : null;
        List<MetaTarget> targets = rawTargets != null ? metaTargets(model, rawTargets) : List.of(MetaTarget.values());
        Object rawRequired = meta != null ? meta.get("required") : null;
        List<MetaTarget> required = rawRequired != null ? metaTargets(model, rawRequired) : List.of();
        List<Member> members = model.attributes(type);
        List<TagAttribute> attributes = new ArrayList<>(members.size());
        for (Member member : members) {
            AttributeType attrType = model.attributeType(type, member, nestedTagType);
            Object defaultValue = member.hasDefault() ? model.plainValue(member.rawDefaultValue()) : null;
            attributes.add(new TagAttribute(member.name(), attrType, defaultValue,
                    aliases(model, type, members, member.name())));
        }
        String deprecatedReason = meta != null && meta.get("deprecatedReason") instanceof String s ? s : "";
        if (deprecatedReason.isEmpty() && model.isDirectlyDeprecated(type)) {
            deprecatedReason = "Deprecated";
        }
        String description = meta != null && meta.get("description") instanceof String s ? s : "";
        boolean repeatable = meta != null && Boolean.TRUE.equals(meta.get("repeatable"));
        return new TagType(model.binaryName(type), name, aliases, description, targets, repeatable, deprecatedReason,
                attributes, required);
    }

    /** The {@link MetaTarget} constants a {@code MetaTarget[]} attribute value names. */
    private static <T, U> List<MetaTarget> metaTargets(AnnotationModel<T, U> model, Object raw) {
        List<MetaTarget> targets = new ArrayList<>();
        if (model.plainValue(raw) instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String enumName) {
                    targets.add(MetaTarget.valueOf(enumName));
                }
            }
        }
        return targets;
    }
}
