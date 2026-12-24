package io.github.pickleflow.glue.annotation.api;

import io.github.pickleflow.platform.api.Lock;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes a {@link io.github.pickleflow.gherkin.annotation.api.Meta @Meta} tag annotation name a shared resource: the
 * element carrying the tag (feature, rule, scenario outline, examples or scenario) holds a {@link Lock} on the resource
 * while it runs, so elements reading it run side by side and an element writing it runs alone.
 *
 * <pre>{@code
 * @Meta(repeatable = true)
 * @SharedResource(accessAttribute = "mode")
 * @Retention(RetentionPolicy.RUNTIME)
 * public @interface ResourceLock {
 *     enum Mode { READ, WRITE }
 *     String value();
 *     Mode mode() default Mode.WRITE;
 * }
 * }</pre>
 *
 * <p>The element holding the lock also takes the constraints of everything in it, which then runs one at a time: a
 * lock on a feature runs its scenarios one after another, inside the feature's lock. The resource and access are read
 * at compile time, so the attributes they come from must be written as constants.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.ANNOTATION_TYPE)
public @interface SharedResource {

    /**
     * @return the resource's name, or empty to take it from the tag's {@code value} attribute
     */
    String value() default "";

    /**
     * @return how the tag uses the resource, unless {@link #accessAttribute()} names an attribute saying it
     */
    Lock.Access access() default Lock.Access.WRITE;

    /**
     * @return the name of a tag attribute holding {@code READ} or {@code WRITE} (an enum constant or a string), or empty
     *         to use {@link #access()}
     */
    String accessAttribute() default "";
}
