package io.github.pickleflow.glue.annotation.api;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Middleware;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TagBehaviorAnnotationsTest {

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
    void tagBehaviorAnnotationsNeverReachTheRuntime() {
        for (Class<?> tag : List.of(Retry.class, Browser.class, ResourceLock.class)) {
            for (Annotation annotation : tag.getAnnotations()) {
                assertThat(annotation.annotationType().getName())
                        .as("tag behavior annotation visible at runtime on %s", tag)
                        .isNotIn(PolicyBy.class.getName(), Group.class.getName(), SharedResource.class.getName(),
                                ConfiguredBy.class.getName());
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
}
