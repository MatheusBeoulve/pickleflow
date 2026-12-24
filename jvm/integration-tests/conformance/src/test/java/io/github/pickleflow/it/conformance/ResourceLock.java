package io.github.pickleflow.it.conformance;

import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.platform.api.SharedResource;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * The conformance kit's {@code @ResourceLock}: what carries it holds a lock on the resource it names while it runs,
 * shared with other readers when its {@code mode} is {@code READ}, alone when it is {@code WRITE}.
 */
@Meta(repeatable = true, description = "Holds a lock on a resource while it runs")
@SharedResource(accessAttribute = "mode")
@Retention(RetentionPolicy.RUNTIME)
public @interface ResourceLock {

    /** How the resource is used. */
    enum Mode { READ, WRITE }

    /** The resource. */
    String value();

    /** How it is used. */
    Mode mode() default Mode.WRITE;
}
