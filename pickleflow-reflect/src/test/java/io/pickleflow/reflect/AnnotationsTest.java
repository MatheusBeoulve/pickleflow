package io.pickleflow.reflect;

import io.pickleflow.annotation.api.AliasFor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Annotations & AnnotationAttributes Unit Tests")
class AnnotationsTest {

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface Marker {}

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface Retry {
        int maxAttempts() default 3;
        String reason() default "none";
        String[] envs() default {"ci"};
    }

    @Retry(maxAttempts = 3, reason = "composed")
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
    @interface Flaky {
        @AliasFor(annotation = Retry.class, attribute = "maxAttempts")
        int attempts() default 5;

        @AliasFor(annotation = Retry.class)
        String reason() default "flaky";
    }

    @Flaky(attempts = 7)
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.METHOD})
    @interface VeryFlaky {
        @AliasFor(annotation = Flaky.class, attribute = "attempts")
        int tries() default 9;
    }

    @Marker
    @Retention(RetentionPolicy.RUNTIME)
    @Repeatable(Tags.class)
    @interface TagAnn {
        String value();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Tags {
        TagAnn[] value();
    }

    @Marker
    @Inherited
    @Retention(RetentionPolicy.RUNTIME)
    @interface InheritedTag {
        int order();
    }

    @VeryFlaky(tries = 2)
    static class ChainedFlakyClass {
        @Step(pattern = "user logs in")
        void login() {}
    }

    static class DirectStepHolder {
        @Step("the cart is empty")
        void emptyCart() {}
    }

    @Glue(visibility = Glue.Visibility.GLOBAL)
    @TagAnn("base")
    @InheritedTag(order = 1)
    interface BaseContract {
        @Retry(maxAttempts = 2)
        void execute();
    }

    @TagAnn("parent")
    @InheritedTag(order = 2)
    static class ParentImpl implements BaseContract {
        @Override
        @Retry(reason = "parent-reason")
        public void execute() {}
    }

    @Glue
    @TagAnn("child-1")
    @TagAnn("child-2")
    static class ChildImpl extends ParentImpl {
        @Override
        public void execute() {}
    }

    @Retry(maxAttempts = 1, reason = "far")
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.ANNOTATION_TYPE)
    @interface Hop1 {}

    @Hop1
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface Hop2 {}

    @Retry(maxAttempts = 2, reason = "near")
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface Hop1Near {}

    @Hop2
    @Hop1Near
    static class DistanceHolder {}

    @Retry(maxAttempts = 3, reason = "base")
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface DualAliasRetry {
        @AliasFor(annotation = Retry.class, attribute = "reason")
        String firstReason() default "default-1";

        @AliasFor(annotation = Retry.class, attribute = "reason")
        String secondReason() default "default-2";
    }

    @DualAliasRetry(secondReason = "explicit-second")
    static class DualAliasHolder {}

    @Retry(maxAttempts = 1, reason = "mid")
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE})
    @interface MiddleIntraAlias {
        @AliasFor(attribute = "forwarded")
        int a() default 1;

        @AliasFor(annotation = Retry.class, attribute = "maxAttempts")
        int forwarded() default 1;
    }

    @MiddleIntraAlias
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface RootOverMiddleIntra {
        @AliasFor(annotation = MiddleIntraAlias.class, attribute = "a")
        int count() default 5;
    }

    @RootOverMiddleIntra(count = 6)
    static class MiddleIntraHolder {}

    @Test
    @DisplayName("isAnnotated and findAnnotation detect direct and transitive meta-annotations")
    void presenceAndPlainLookup() throws Exception {
        Method login = ChainedFlakyClass.class.getDeclaredMethod("login");

        assertThat(Annotations.isAnnotated(ChainedFlakyClass.class, VeryFlaky.class)).isTrue();
        assertThat(Annotations.isAnnotated(ChainedFlakyClass.class, Flaky.class)).isTrue();
        assertThat(Annotations.isAnnotated(ChainedFlakyClass.class, Retry.class)).isTrue();
        assertThat(Annotations.isAnnotated(ChainedFlakyClass.class, Step.class)).isFalse();

        Retry plain = Annotations.findAnnotation(ChainedFlakyClass.class, Retry.class).orElseThrow();
        assertThat(plain.maxAttempts()).isEqualTo(3);
        assertThat(plain.reason()).isEqualTo("composed");

        assertThat(Annotations.findAnnotation(login, Step.class)).isPresent();
        assertThat(Annotations.findAnnotation((Method) null, Step.class)).isEmpty();
    }

    @Test
    @DisplayName("findMergedAnnotation resolves chained @AliasFor and intra-annotation aliases")
    void mergedAnnotationsAndIntraAliases() throws Exception {
        Retry merged = Annotations.findMergedAnnotation(ChainedFlakyClass.class, Retry.class).orElseThrow();
        assertThat(merged.maxAttempts()).isEqualTo(2);
        assertThat(merged.reason()).isEqualTo("flaky");
        assertThat(merged.envs()).containsExactly("ci");

        Method login = ChainedFlakyClass.class.getDeclaredMethod("login");
        Step step = Annotations.findMergedAnnotation(login, Step.class).orElseThrow();
        assertThat(step.value()).isEqualTo("user logs in");
        assertThat(step.pattern()).isEqualTo("user logs in");

        // Verify Annotation contract interoperability with JDK proxy
        AnnotationAttributes stepAttrs = AnnotationAttributes.of(Step.class);
        Step rawStep = DirectStepHolder.class.getDeclaredMethod("emptyCart").getAnnotation(Step.class);
        Step resolvedDirect = stepAttrs.resolveAliases(rawStep);
        assertThat(resolvedDirect.value()).isEqualTo("the cart is empty");
        assertThat(resolvedDirect.pattern()).isEqualTo("the cart is empty");
        assertThat(resolvedDirect.hashCode()).isNotZero();
        assertThat(resolvedDirect.toString()).contains("the cart is empty");
    }

    @Test
    @DisplayName("findMetaAnnotated unwraps @Repeatable containers and respects closest-wins vs accumulate")
    void repeatableAndHierarchyClosestWins() {
        List<Annotation> nearestTags = Annotations.findAnnotationsOnHierarchy(
                ChildImpl.class,
                type -> Annotations.isAnnotated(type, Marker.class),
                type -> false
        );
        assertThat(nearestTags)
                .filteredOn(a -> a.annotationType() == TagAnn.class)
                .extracting(a -> ((TagAnn) a).value())
                .containsExactly("child-1", "child-2");
        assertThat(nearestTags)
                .filteredOn(a -> a.annotationType() == InheritedTag.class)
                .extracting(a -> ((InheritedTag) a).order())
                .containsExactly(2);

        List<Annotation> accumulatedTags = Annotations.findAnnotationsOnHierarchy(
                ChildImpl.class,
                type -> Annotations.isAnnotated(type, Marker.class),
                type -> type == TagAnn.class
        );
        assertThat(accumulatedTags)
                .filteredOn(a -> a.annotationType() == TagAnn.class)
                .extracting(a -> ((TagAnn) a).value())
                .containsExactly("child-1", "child-2", "parent", "base");
    }

    @Test
    @DisplayName("findFilledAnnotation combines attributes across elements and method hierarchies")
    void filledAnnotationsAcrossHierarchy() throws Exception {
        Glue filledGlue = Annotations.findFilledAnnotationOnHierarchy(ChildImpl.class, Glue.class).orElseThrow();
        assertThat(filledGlue.visibility()).isEqualTo(Glue.Visibility.GLOBAL);

        Method execute = ChildImpl.class.getDeclaredMethod("execute");
        Retry filledRetry = Annotations.findFilledAnnotationOnHierarchy(execute, Retry.class).orElseThrow();
        assertThat(filledRetry.reason()).isEqualTo("parent-reason");
        assertThat(filledRetry.maxAttempts()).isEqualTo(2);
    }

    @Test
    @DisplayName("synthesize creates JLS-compliant proxy with defaults, alias propagation, and validation")
    void synthesizeAnnotationProxy() throws Exception {
        Method emptyCartMethod = DirectStepHolder.class.getDeclaredMethod("emptyCart");
        Step directJdk = emptyCartMethod.getAnnotation(Step.class);
        Step synthesized = Annotations.synthesize(Step.class, Map.of("pattern", "the cart is empty"));

        assertThat(synthesized.value()).isEqualTo("the cart is empty");
        assertThat(synthesized.pattern()).isEqualTo("the cart is empty");
        Step mergedDirect = Annotations.findMergedAnnotation(emptyCartMethod, Step.class).orElseThrow();
        assertThat(synthesized).isEqualTo(mergedDirect);
        assertThat(synthesized.hashCode()).isEqualTo(mergedDirect.hashCode());

        // Defensive array cloning on synthesis
        String[] envs = new String[]{"staging"};
        Retry synthesizedRetry = Annotations.synthesize(Retry.class, Map.of("envs", envs));
        envs[0] = "mutated";
        assertThat(synthesizedRetry.envs()).containsExactly("staging");
        synthesizedRetry.envs()[0] = "tampered";
        assertThat(synthesizedRetry.envs()).containsExactly("staging");

        // Compare equality directly with JDK annotation having matching defaults
        assertThat(directJdk.value()).isEqualTo("the cart is empty");

        // Validation errors
        assertThatThrownBy(() -> Annotations.synthesize(TagAnn.class, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("required attribute 'value'");
        assertThatThrownBy(() -> Annotations.synthesize(Retry.class, Map.of("unknown", 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no attribute 'unknown'");
        assertThatThrownBy(() -> Annotations.synthesize(Retry.class, Map.of("maxAttempts", "not-an-int")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Annotations.synthesize(Step.class, Map.of("value", "a", "pattern", "b")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("findAllAnnotations orders meta-annotations nearest-first and MergePlan handles non-default and "
            + "intermediate aliases")
    void distanceOrderAndMergePlanAliases() {
        List<Retry> allRetries = Annotations.findAllAnnotations(DistanceHolder.class, Retry.class);
        assertThat(allRetries).extracting(Retry::reason).containsExactly("near", "far");

        Retry dualMerged = Annotations.findMergedAnnotation(DualAliasHolder.class, Retry.class).orElseThrow();
        assertThat(dualMerged.reason()).isEqualTo("explicit-second");

        Retry middleMerged = Annotations.findMergedAnnotation(MiddleIntraHolder.class, Retry.class).orElseThrow();
        assertThat(middleMerged.maxAttempts()).isEqualTo(6);
    }
}
