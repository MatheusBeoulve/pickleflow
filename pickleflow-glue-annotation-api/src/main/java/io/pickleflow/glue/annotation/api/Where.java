package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Attaches an Extended Gherkin query expression (for example {@code "@Retry(maxAttempts >= 2) AND NOT @wip"}) to a glue
 * class, package, method, or composed filter annotation. It is matched against each node;
 * it does not apply to {@link Observer} listeners, which observe the whole run.
 *
 * <p>Combines via logical {@code AND} with any {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations
 * declared alongside it.</p>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.PACKAGE, ElementType.ANNOTATION_TYPE})
public @interface Where {

    /**
     * @return Extended Gherkin query expression selecting matching specifications or scenarios
     */
    String value();
}
