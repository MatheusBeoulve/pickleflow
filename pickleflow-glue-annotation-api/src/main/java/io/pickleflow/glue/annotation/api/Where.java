package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Attaches an Extended Gherkin query expression
 * ({@link io.pickleflow.gherkin.model.query.QueryLanguageParser}, for example
 * {@code "@Retry(maxAttempts >= 2) AND NOT @wip"}) to a glue class, package, method, or composed filter annotation,
 * narrowing its glue to what the expression matches: a {@link Step} binds only in the scenarios it matches, and an
 * {@link Around} method wraps only the lifetimes of the nodes it matches. It does not apply to {@link Observer}
 * listeners, which observe the whole run, nor to the conversions ({@link ParameterType}, {@link DataTableType},
 * {@link DocStringType} and {@link DefaultConverter}), which apply everywhere.
 *
 * <p>Combines via logical {@code AND} with any {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations
 * declared alongside it, and with the expressions of the method's class and package.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.PACKAGE, ElementType.ANNOTATION_TYPE})
public @interface Where {

    /**
     * @return the Extended Gherkin query expression selecting the scenarios and nodes the glue applies to
     */
    String value();
}
