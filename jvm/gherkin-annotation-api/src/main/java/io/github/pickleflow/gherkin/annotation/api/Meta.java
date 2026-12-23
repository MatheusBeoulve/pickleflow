package io.github.pickleflow.gherkin.annotation.api;

import io.github.pickleflow.gherkin.model.tag.MetaTarget;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Turns an annotation type into a first-class Gherkin tag.
 *
 * <p>Every annotation meta-annotated with {@code @Meta} becomes an auto-completable tag in
 * {@code .feature} files, can be queried on the JVM with {@code MetaQueries}, and can be bound to an annotation
 * instance on demand via {@code TagBinder}.</p>
 *
 * <pre>{@code
 * @Meta(description = "Retry policy", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
 * @Retention(RetentionPolicy.RUNTIME)
 * public @interface Retry {
 *     int maxAttempts() default 3;
 *     String reason();
 * }
 * }</pre>
 *
 * <p>which is usable in a feature as {@code @Retry(reason = "flaky network")}.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
public @interface Meta {

    /**
     * Tag name used in feature files (without the leading {@code @}).
     * Defaults to the simple name of the annotated annotation type.
     *
     * @return the tag name override, or an empty string for the simple class name
     */
    String value() default "";

    /**
     * Other names the tag may be written with, such as translations ({@code Reintentar} for {@code Retry}), without
     * the leading {@code @}. They are found, bound, queried and validated as the tag itself.
     *
     * @return the alternative tag names; none by default
     */
    String[] aliases() default {};

    /**
     * Human readable description, shown in completion and hover documentation.
     *
     * @return the description
     */
    String description() default "";

    /**
     * Gherkin AST elements where this tag is permitted to appear.
     * Defaults to all elements (Feature, Rule, Scenario, Examples).
     *
     * @return permitted AST targets
     */
    MetaTarget[] targets() default {
        MetaTarget.FEATURE,
        MetaTarget.RULE,
        MetaTarget.SCENARIO,
        MetaTarget.EXAMPLES
    };

    /**
     * Gherkin AST elements that must carry this tag, every one of them: a {@code FEATURE} here makes the tag mandatory
     * on every feature. A tag on an enclosing element counts, as tags are inherited: an {@code @Owner} on a feature
     * satisfies a requirement on its rules, scenarios and Examples. Each required element must be one of
     * {@link #targets()} or be enclosed by one, or the tag type is invalid. Defaults to none.
     *
     * @return the elements on which the tag is mandatory
     */
    MetaTarget[] required() default {};

    /**
     * Indicates whether multiple instances of this tag can be placed on the same AST element.
     * Defaults to {@code false}.
     *
     * <p>Also decides how the tag is inherited by step classes and methods: a non-repeatable tag declared closer
     * (on the subclass or overriding method) hides the same tag on superclasses, interfaces and overridden methods,
     * while a repeatable tag is collected from the whole hierarchy.</p>
     *
     * @return true if repeatable
     */
    boolean repeatable() default false;

    /**
     * Explains why this tag is deprecated, and optionally suggests a replacement.
     * When non-empty, editors and validators emit a deprecation warning for this tag.
     *
     * @return deprecation reason or empty string if active
     */
    String deprecatedReason() default "";
}

