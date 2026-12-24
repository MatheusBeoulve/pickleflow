package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.annotation.api.AliasFor;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Making annotation instances from tag values, and reading {@code @Meta} through composed annotations. */
class AnnotationSupportTest {

    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        @AliasFor(attribute = "maxAttempts")
        int value() default 3;

        @AliasFor(attribute = "value")
        int maxAttempts() default 3;

        String reason();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Mismatched {
        @AliasFor(attribute = "label")
        int count() default 0;

        String label() default "";
    }

    /** A meta-annotation whose {@code value} sets the {@code @Meta} description of what it annotates. */
    @Meta(description = "described elsewhere")
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.ANNOTATION_TYPE)
    @interface Described {
        @AliasFor(annotation = Meta.class, attribute = "description")
        String value() default "";
    }

    @Described("Owned by a team")
    @Retention(RetentionPolicy.RUNTIME)
    @interface Owner {
        String team();
    }

    @Described
    @Retention(RetentionPolicy.RUNTIME)
    @interface Plain {
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.ANNOTATION_TYPE)
    @interface BadTarget {
        @AliasFor(annotation = Meta.class, attribute = "nope")
        String value() default "";
    }

    @BadTarget("x")
    @Retention(RetentionPolicy.RUNTIME)
    @interface UsesBadTarget {
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.ANNOTATION_TYPE)
    @interface BadType {
        @AliasFor(annotation = Meta.class, attribute = "repeatable")
        String value() default "";
    }

    @BadType("x")
    @Retention(RetentionPolicy.RUNTIME)
    @interface UsesBadType {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.ANNOTATION_TYPE)
    @CycleB
    @interface CycleA {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.ANNOTATION_TYPE)
    @CycleA
    @interface CycleB {
    }

    @Test
    void synthesizesAnInstanceResolvingAliasesEitherWay() {
        assertThat(AnnotationSupport.synthesize(Retry.class, Map.of("value", 5, "reason", "flaky")).maxAttempts())
                .isEqualTo(5);
        assertThat(AnnotationSupport.synthesize(Retry.class, Map.of("maxAttempts", 4, "reason", "x")).value())
                .isEqualTo(4);
        assertThat(AnnotationSupport.synthesize(Retry.class, Map.of("value", 2, "maxAttempts", 2, "reason", "x"))
                .value()).isEqualTo(2);
    }

    @Test
    void refusesValuesThatDoNotFitTheAnnotation() {
        assertThatThrownBy(() -> AnnotationSupport.synthesize(Retry.class, Map.of("nope", 1, "reason", "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("@Retry has no attribute 'nope'");
        assertThatThrownBy(() -> AnnotationSupport.synthesize(Retry.class, Map.of("value", "three", "reason", "x")))
                .hasMessage("Attribute 'value' of @Retry requires int but got java.lang.String");
        assertThatThrownBy(() -> AnnotationSupport.synthesize(Retry.class, Map.of("value", 2)))
                .hasMessage("@Retry is missing required attribute 'reason'");
        assertThatThrownBy(() -> AnnotationSupport.synthesize(Retry.class, Map.of("value", 2, "maxAttempts", 3,
                "reason", "x"))).hasMessageContaining("'value'").hasMessageContaining("'maxAttempts'")
                .hasMessageEndingWith("of @Retry are aliases of each other but declare different values");
        assertThatThrownBy(() -> AnnotationSupport.synthesize(Mismatched.class, Map.of()))
                .hasMessageEndingWith("must name an attribute of the same type");
    }

    @Test
    void aComposedAnnotationSetsTheMetaValuesItAliases() {
        assertThat(AnnotationSupport.meta(Owner.class)).containsEntry("description", "Owned by a team");
        assertThat(TagTypes.of(Owner.class).description()).isEqualTo("Owned by a team");
        assertThat(AnnotationSupport.meta(Plain.class)).as("an alias left at its default keeps the meta value")
                .containsEntry("description", "described elsewhere");
        assertThat(AnnotationSupport.isMeta(Owner.class)).isTrue();
    }

    @Test
    void anAliasOfMetaMustNameAMetaAttributeOfItsType() {
        assertThatThrownBy(() -> AnnotationSupport.meta(UsesBadTarget.class)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("references unknown attribute 'nope'");
        assertThatThrownBy(() -> AnnotationSupport.meta(UsesBadType.class)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must return boolean to override @Meta.repeatable");
    }

    @Test
    void annotationsThatAnnotateEachOtherCarryNoMeta() {
        assertThat(AnnotationSupport.meta(CycleA.class)).isNull();
        assertThat(AnnotationSupport.isMeta(CycleB.class)).isFalse();
    }
}
