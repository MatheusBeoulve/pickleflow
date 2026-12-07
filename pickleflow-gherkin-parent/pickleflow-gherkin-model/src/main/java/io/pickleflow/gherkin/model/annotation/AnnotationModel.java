package io.pickleflow.gherkin.model.annotation;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Backend adapter over an annotation representation (reflection, class files, compiler elements, or IDE PSI).
 *
 * @param <T> annotation type handle
 * @param <U> annotation usage handle
 * @since 0.1.0
 */
public interface AnnotationModel<T, U> {

    /**
     * Parsed {@code @AliasFor} metadata on an annotation attribute method.
     *
     * @param targetAnnotation target annotation class name, or empty / {@link ComposedAnnotations#ANNOTATION} for the
     *                         declaring type
     * @param targetAttribute  target attribute name, or empty to mirror the declaring attribute's own name
     * @since 0.1.0
     */
    record AliasMeta(String targetAnnotation, String targetAttribute) {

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
    record Member(String name, String description, @Nullable Object rawDefaultValue, boolean hasDefault,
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
     * @return its plain representation, or {@code null}
     */
    @Nullable Object plainValue(@Nullable Object rawValue);

    /**
     * @param usage an annotation usage that may be a repeatable container annotation (e.g. {@code @Step.List})
     * @return nested annotation usages carried by {@code usage}, or empty when none
     */
    default List<U> repeatedAnnotations(U usage) {
        return List.of();
    }
}
