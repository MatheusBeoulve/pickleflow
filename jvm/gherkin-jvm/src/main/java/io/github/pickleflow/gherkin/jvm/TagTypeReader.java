package io.github.pickleflow.gherkin.jvm;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Reads {@link Meta @Meta} tag schemas from any {@link TagAnnotationModel} (reflection, ClassGraph class files,
 * {@code javax.lang.model} elements, or IDE PSI), delegating annotation composition and {@code @AliasFor} resolution to
 * {@link ComposedAnnotations}.
 *
 * @since 0.1.0
 */
public final class TagTypeReader {

    /** Fully qualified name of {@link Meta}. */
    public static final String META = Meta.class.getName();

    private static final Map<String, Class<?>> META_ATTRIBUTE_TYPES = Map.of(
            "value", String.class,
            "aliases", String[].class,
            "targets", MetaTarget[].class,
            "required", MetaTarget[].class,
            "description", String.class,
            "repeatable", boolean.class,
            "deprecatedReason", String.class);

    /**
     * Extension of {@link AnnotationModel} supplying attribute type metadata and {@code @Meta} validation for
     * {@link TagType} extraction.
     *
     * @param <T> annotation type handle
     * @param <U> annotation usage handle
     * @since 0.1.0
     */
    public interface TagAnnotationModel<T, U> extends AnnotationModel<T, U> {

        /**
         * @param type          the declaring annotation type
         * @param member        the attribute member
         * @param nestedTagType resolver for nested annotation attribute types
         * @return the attribute type, or {@code null} when unreadable in lenient mode
         */
        @Nullable AttributeType attributeType(T type, Member member, Function<T, @Nullable TagType> nestedTagType);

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
            return directAnnotation(type, ComposedAnnotations.DEPRECATED) != null;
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
     * @param <T>   annotation type handle
     * @param <U>   annotation usage handle
     * @param model annotation model adapter
     * @param type  an annotation type
     * @return whether {@code type} carries {@link Meta @Meta}, directly or through composed annotations
     */
    public static <T, U> boolean isMeta(AnnotationModel<T, U> model, T type) {
        return ComposedAnnotations.isCarrier(model, type, META);
    }

    /**
     * Resolves the {@link Meta @Meta} attribute values of {@code type} strictly (validating {@code @AliasFor} targets
     * and return types).
     *
     * @param <T>   annotation type handle
     * @param <U>   annotation usage handle
     * @param model tag annotation model adapter
     * @param type  an annotation type
     * @return the resolved {@code @Meta} attributes, or {@code null} when {@code type} carries no {@code @Meta}
     */
    public static <T, U> @Nullable Map<String, Object> meta(TagAnnotationModel<T, U> model, T type) {
        return ComposedAnnotations.resolveComposed(model, type, META, strictValidator(model));
    }

    /**
     * Reads a {@link TagType} strictly from {@code type}, throwing when {@code @Meta} overrides or attributes are
     * invalid.
     *
     * @param <T>           annotation type handle
     * @param <U>           annotation usage handle
     * @param model         tag annotation model adapter
     * @param type          an annotation type
     * @param nestedTagType resolver for nested annotation attribute types
     * @return the tag type schema
     */
    public static <T, U> TagType read(TagAnnotationModel<T, U> model,
                                      T type,
                                      Function<T, @Nullable TagType> nestedTagType) {
        Map<String, Object> meta = meta(model, type);
        return Objects.requireNonNull(buildTagType(model, type, meta, nestedTagType, false), "tagType");
    }

    /**
     * Reads a {@link TagType} leniently for live IDE PSI editing, ignoring incomplete enum literals, unsupported
     * attribute types while typing, or invalid {@code @Meta} constraints.
     *
     * @param <T>           annotation type handle
     * @param <U>           annotation usage handle
     * @param model         tag annotation model adapter
     * @param type          an annotation type
     * @param nestedTagType resolver for nested annotation attribute types
     * @return the tag type schema, or {@code null} if the annotation cannot form a valid {@link TagType} yet
     */
    public static <T, U> @Nullable TagType readLenient(TagAnnotationModel<T, U> model,
                                                       T type,
                                                       Function<T, @Nullable TagType> nestedTagType) {
        Map<String, Object> meta = ComposedAnnotations.resolveComposed(model, type, META);
        return buildTagType(model, type, meta, nestedTagType, true);
    }

    private static <T, U> ComposedAnnotations.OverrideValidator<T> strictValidator(TagAnnotationModel<T, U> model) {
        return (composed, member, target) -> {
            Class<?> expectedType = META_ATTRIBUTE_TYPES.get(target);
            if (expectedType == null) {
                throw new IllegalStateException("@AliasFor on " + member.description()
                        + " references unknown attribute '" + target + "' of @" + META);
            }
            model.validateMetaOverrideType(composed, member, target, expectedType);
        };
    }

    private static <T, U> @Nullable TagType buildTagType(TagAnnotationModel<T, U> model,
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
        List<AnnotationModel.Member> members = model.attributes(type);
        List<TagAttribute> attributes = new ArrayList<>(members.size());
        for (AnnotationModel.Member member : members) {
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
                    ComposedAnnotations.aliases(model, type, members, member.name())));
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
