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
 * narrowing its glue to what the expression matches: a {@link Step} binds only in the scenarios it matches, an
 * {@link Around} method wraps only the lifetimes of the nodes it matches, and a tag's {@code @PolicyBy} applies only
 * to the nodes it matches. It does not apply to {@link Observer}
 * listeners, which observe the whole run, nor to the conversions ({@link ParameterType}, {@link DataTableType},
 * {@link DocStringType} and {@link DefaultConverter}), which apply everywhere.
 *
 * <p>Combines via logical {@code AND} with any {@link io.pickleflow.gherkin.model.tag.Meta @Meta} tag annotations
 * declared alongside it, and with the expressions of the method's class and package.</p>
 *
 * <p>How it is matched:</p>
 * <ul>
 *   <li>A step definition narrowed this way specializes one that applies everywhere: where both match a step, the
 *   narrowed one runs. Two that both apply are still ambiguous.</li>
 *   <li>An around is matched against the node it wraps: a feature or rule around against that feature's or rule's
 *   own tags, not those of the scenarios in it.</li>
 *   <li>A tag that is not repeatable is decided by the nearest element carrying it: a scenario's {@code @Retry(3)}
 *   hides its feature's {@code @Retry(2)}.</li>
 *   <li>A tag value written as a configuration placeholder ({@code ${retries}}) is read when the run starts, so
 *   filters see its value; one written as an expression ({@code #{...}}) is read when its scope runs, so filters see
 *   it as written.</li>
 * </ul>
 *
 * <pre>{@code
 * @Where("@payments")
 * class PaymentSteps {
 *
 *     @When("the shopper pays by card")
 *     void payByCard() { ... }
 *
 *     @Where("NOT @offline")
 *     @Around(scope = "scenario")
 *     void withGateway(... scenario) throws Throwable { ... }
 * }
 * }</pre>
 *
 * <p>Can be meta-annotated, to name a filter used often:</p>
 *
 * <pre>{@code
 * @Where("@smoke AND NOT @wip")
 * @Retention(RetentionPolicy.RUNTIME)
 * @Target({ElementType.TYPE, ElementType.METHOD})
 * public @interface Smoke {
 * }
 * }</pre>
 *
 * <p>An attribute of a meta-annotated filter that overrides {@code Where.value()} through {@code @AliasFor} must
 * declare a default, so the filter annotation can be used without repeating the query.</p>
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
