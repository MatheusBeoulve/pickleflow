package io.pickleflow.reflect;

import io.pickleflow.annotation.api.AliasFor;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CachingTest {

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface Base {
        @AliasFor(attribute = "name")
        String value() default "";

        @AliasFor(attribute = "value")
        String name() default "";

        int[] codes() default {};
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD})
    @Base
    @interface Composed {
        @AliasFor(annotation = Base.class, attribute = "name")
        String label() default "";
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Labelled {
        String label();

        int[] codes() default {};
    }

    @Base(name = "plain", codes = {1, 2})
    @Labelled(label = "plain", codes = {1, 2})
    static class Plain {}

    static class Methods {
        @Composed(label = "merged")
        void merged() {}
    }

    @Test
    void mergesClassesAndMethodsOnce() throws Exception {
        Method method = Methods.class.getDeclaredMethod("merged");
        Base first = Annotations.findMergedAnnotation(method, Base.class).orElseThrow();
        assertThat(first.name()).isEqualTo("merged");
        assertThat(first.value()).isEqualTo("merged");
        assertThat(Annotations.findMergedAnnotation(method, Base.class).orElseThrow()).isSameAs(first);
        assertThat(Annotations.findMergedAnnotation(Methods.class.getDeclaredMethod("merged"), Base.class).orElseThrow())
                .isSameAs(first);
        assertThat(Annotations.findMergedAnnotation(Plain.class, Composed.class)).isEmpty();
        assertThat(Annotations.findMergedAnnotation(Plain.class, Composed.class)).isEmpty();
    }

    @Test
    void synthesizedInstancesBehaveLikeJdkOnes() {
        Labelled jdk = Plain.class.getAnnotation(Labelled.class);
        Labelled synthesized = AnnotationAttributes.of(Labelled.class)
                .synthesize(Map.of("label", "plain", "codes", new int[]{1, 2}));
        assertThat(synthesized).isEqualTo(jdk);
        assertThat(jdk).isEqualTo(synthesized);
        assertThat(synthesized.hashCode()).isEqualTo(jdk.hashCode()).isEqualTo(synthesized.hashCode());
        synthesized.codes()[0] = 99;
        assertThat(synthesized.codes()).containsExactly(1, 2);
        assertThat(synthesized.annotationType()).isEqualTo(Labelled.class);
        assertThat(synthesized.toString()).contains("label=plain");

        Base aliased = AnnotationAttributes.of(Base.class).synthesize(Map.of("value", "plain", "codes", new int[]{1, 2}));
        assertThat(aliased.name()).isEqualTo("plain");
        assertThat(aliased).isEqualTo(Plain.class.getAnnotation(Base.class));
    }

    @Test
    void readsAttributesOfJdkInstances() {
        Base jdk = Plain.class.getAnnotation(Base.class);
        AnnotationAttributes attributes = AnnotationAttributes.of(Base.class);
        assertThat(attributes.get(jdk, "value")).isEqualTo("plain");
        assertThat((int[]) attributes.get(jdk, "codes")).containsExactly(1, 2);
        assertThat(attributes.toMap(jdk)).containsEntry("name", "plain");
    }
}
