package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Middleware;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProcessorApiTest {

    /** A tag library's {@code @Retry}: bound at runtime, so the tag itself keeps RUNTIME retention. */
    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO})
    @PolicyBy(value = RetryMiddleware.class, order = -100)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        int maxAttempts() default 3;
    }

    /** A tag policy: a middleware constructed with the tag. */
    public record RetryMiddleware(Retry retry) implements Middleware {
        @Override
        public void execute(Execution execution) throws Throwable {
            for (int attempt = 1; ; attempt++) {
                try {
                    execution.proceed();
                    return;
                } catch (Throwable failure) {
                    if (attempt >= retry.maxAttempts()) {
                        throw failure;
                    }
                }
            }
        }
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @Group(strategy = Group.Strategy.POOL, concurrency = 4)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Browser {
        String value();
    }

    @Meta(repeatable = true)
    @SharedResource(accessAttribute = "mode")
    @Retention(RetentionPolicy.RUNTIME)
    @interface ResourceLock {
        enum Mode { READ, WRITE }

        String value();

        Mode mode() default Mode.WRITE;
    }

    @Test
    void processorAnnotationsNeverReachTheRuntime() {
        for (Class<?> tag : List.of(Retry.class, Browser.class, ResourceLock.class)) {
            for (Annotation annotation : tag.getAnnotations()) {
                assertThat(annotation.annotationType().getPackageName())
                        .as("processor-api annotation visible at runtime on %s", tag)
                        .isNotEqualTo(ProcessorApiTest.class.getPackageName());
            }
        }
        assertThat(Retry.class.isAnnotationPresent(Meta.class)).isTrue();
        assertThat(Browser.class.isAnnotationPresent(Meta.class)).isTrue();
    }

    @Test
    void theAnnotationsDefaultToTheirDocumentedBehavior() throws NoSuchMethodException {
        assertThat(Group.class.getMethod("value").getDefaultValue()).as("the pool named by the tag").isEqualTo("");
        assertThat(Group.class.getMethod("strategy").getDefaultValue()).isEqualTo(Group.Strategy.SERIAL);
        assertThat(Group.class.getMethod("concurrency").getDefaultValue()).isEqualTo(0);
        assertThat(SharedResource.class.getMethod("value").getDefaultValue()).isEqualTo("");
        assertThat(SharedResource.class.getMethod("access").getDefaultValue()).isEqualTo(Lock.Access.WRITE);
        assertThat(SharedResource.class.getMethod("accessAttribute").getDefaultValue()).isEqualTo("");
        assertThat(PolicyBy.class.getMethod("value").getDefaultValue()).as("a policy must be named").isNull();
        assertThat(PolicyBy.class.getMethod("order").getDefaultValue()).isEqualTo(0);
    }

    @Test
    void theAnnotationsGoOnTagAnnotationsAndStayInClassFiles() {
        for (Class<? extends Annotation> annotation : List.of(PolicyBy.class, Group.class, SharedResource.class)) {
            assertThat(annotation.getAnnotation(Target.class).value()).as("%s's targets", annotation)
                    .containsExactly(ElementType.ANNOTATION_TYPE);
            assertThat(annotation.getAnnotation(Retention.class).value()).as("%s's retention", annotation)
                    .isEqualTo(RetentionPolicy.CLASS);
            assertThat(annotation.isAnnotationPresent(Documented.class)).isTrue();
        }
    }

    @Test
    void featureSourceReadsTheUrisItAccepts() {
        Map<String, String> resources = Map.of(
                "classpath:features/checkout.feature", "Feature: Checkout",
                "classpath:features/billing/pricing.feature", "Feature: Pricing");
        FeatureSource firstLines = new FeatureSource() {
            @Override
            public boolean accepts(URI uri) {
                return "classpath".equals(uri.getScheme()) && uri.toString().endsWith(".feature");
            }

            @Override
            public List<Feature> features(URI uri) {
                return List.of(Feature.builder()
                        .name(resources.get(uri.toString()).substring("Feature: ".length()))
                        .sourceUri(uri)
                        .build());
            }
        };

        assertThat(firstLines.accepts(URI.create("file:/tmp/notes.txt"))).isFalse();
        assertThat(resources.keySet().stream().sorted().map(URI::create).filter(firstLines::accepts)
                .flatMap(uri -> firstLines.features(uri).stream()))
                .extracting(Feature::name, f -> String.valueOf(f.sourceUri()))
                .containsExactly(
                        Tuple.tuple("Pricing", "classpath:features/billing/pricing.feature"),
                        Tuple.tuple("Checkout", "classpath:features/checkout.feature"));
    }

    @Test
    void glueSourceDefaultsAndValueTypesValidateInputs() {
        GlueSource empty = new GlueSource() {};
        assertThat(empty.declaresGlue(null, null)).isFalse();
        assertThat(empty.isTransposed(null, null)).isFalse();
        assertThat(empty.dataTableAdapter(null, null)).isNull();
        assertThat(empty.docStringAdapter(null, null)).isNull();
        assertThat(empty.read(null, null, null)).isSameAs(GlueSource.Contribution.EMPTY);
        assertThat(GlueSource.Contribution.EMPTY.isEmpty()).isTrue();

        var adapter = new GlueSource.TypeAdapter("com.example.Adapter", "convert");
        assertThat(adapter.adapterClass()).isEqualTo("com.example.Adapter");
        assertThatThrownBy(() -> new GlueSource.TypeAdapter(" ", "convert"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GlueSource.HookParameter.Adapted("com.example.Adapter", "", false))
                .isInstanceOf(IllegalArgumentException.class);

        var step = new GlueSource.StepDeclaration(StepType.Kind.ANY, "I have {int}",
                StepType.PatternKind.EXPRESSION, "", "");
        var hook = new GlueSource.HookDeclaration("scenario", GlueSource.HookPhase.BEFORE, 100, "@smoke",
                new GlueSource.HookParameter.None());
        var contribution = new GlueSource.Contribution(List.of(step), List.of(hook), List.of());
        assertThat(contribution.isEmpty()).isFalse();
        assertThat(contribution.steps()).containsExactly(step);
        assertThat(contribution.hooks()).containsExactly(hook);
    }
}
