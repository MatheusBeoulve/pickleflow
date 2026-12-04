package io.pickleflow.processor.api;

import io.pickleflow.platform.api.Middleware;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives a {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotation its behavior, such as {@code @Retry},
 * {@code @Timeout} or {@code @ResourceLock}: a policy wrapping, from outside, every scenario carrying the tag directly
 * or by inheritance. The named {@link Middleware} has a public constructor taking the tag; the processor constructs it
 * with the tag's value on that scenario (a literal for constant attributes, resolved per run for attributes written as
 * expressions) and puts it in the node's {@link io.pickleflow.platform.api.Node#policies() policies}; it finds anything
 * else it needs through the {@link io.pickleflow.platform.api.Execution#lifetime() lifetime} it runs in.
 *
 * <pre>{@code
 * @Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO})
 * @PolicyBy(RetryMiddleware.class)
 * @Retention(RetentionPolicy.RUNTIME)
 * public @interface Retry { int maxAttempts() default 3; }
 *
 * public record RetryMiddleware(Retry retry) implements Middleware { ... }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.ANNOTATION_TYPE)
public @interface PolicyBy {

    /**
     * @return the tag's policy, with a public constructor taking the tag
     */
    Class<? extends Middleware> value();

    /**
     * @return ordering priority among the policies of one scenario (lower wraps outermost)
     */
    int order() default 0;
}
