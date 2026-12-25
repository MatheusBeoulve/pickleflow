package io.github.pickleflow.platform.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives a {@code @Meta} tag annotation its behavior, such as {@code @Retry} or
 * {@code @Timeout}: a policy wrapping, from outside, every scenario carrying the tag directly or by inheritance (a tag
 * on a feature, rule or examples reaches the scenarios in it). The indexer constructs the named {@link Middleware} with the tag
 * as an instance of its annotation, generated so that no reflection is needed, and puts it in the scenario's
 * {@link Node#policies() policies}; the middleware finds anything else it needs through the
 * {@link Execution#lifetime() lifetime} it runs in, its scenario's parent's.
 * A {@code @Where} on the tag annotation itself narrows the policy with the same filter steps and arounds use; the
 * {@code @Where} and tags of the types and package the tag is declared in do not.
 *
 * <ul>
 *   <li>The middleware is a public, concrete class, top-level or public static nested, with a public constructor
 *       taking the tag.</li>
 *   <li>A tag that is not {@code repeatable} gives one policy, as
 *       the element nearest the scenario writes it: a scenario's {@code @Retry(maxAttempts = 5)} overrides its
 *       feature's {@code @Retry(maxAttempts = 2)}. A repeatable tag gives one policy each time it is written.</li>
 *   <li>Policies of one scenario wrap it in {@link #order()}, then in the order its tags are written, the feature's
 *       first.</li>
 *   <li>Each is a {@link Policy} named after its tag, such as {@code @Retry}; a middleware that is also
 *       {@link Attributed} declares what it is to the run's plan, such as {@value Policy#RERUNS} for one that may run
 *       the scenario again.</li>
 * </ul>
 *
 * <pre>{@code
 * @Meta(targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO})
 * @PolicyBy(RetryMiddleware.class)
 * @Retention(RetentionPolicy.RUNTIME)
 * public @interface Retry { int maxAttempts() default 3; }
 *
 * public record RetryMiddleware(Retry retry) implements Middleware, Attributed {
 *     public Map<String, Value> attributes() {
 *         return Map.of(Policy.RERUNS, new Value.Flag(retry.maxAttempts() > 1));
 *     }
 *     ...
 * }
 * }</pre>
 *
 * @since 0.1.0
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
