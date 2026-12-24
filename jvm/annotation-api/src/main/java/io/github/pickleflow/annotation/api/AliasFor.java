package io.github.pickleflow.annotation.api;

import java.lang.annotation.Annotation;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that an attribute of a <em>composed</em> annotation overrides an attribute of one of the
 * annotations it is meta-annotated with.
 *
 * <pre>{@code
 * @Timeout(seconds = 30)
 * @Retention(RetentionPolicy.RUNTIME)
 * public @interface Slow {
 *     @AliasFor(annotation = Timeout.class, attribute = "seconds")
 *     int limit() default 120;
 * }
 * }</pre>
 *
 * <p>Read as merged, {@code @Timeout.seconds} resolves to the value of {@code @Slow.limit} when it is not its default:
 * 60 for {@code @Slow(limit = 60)}. Left at its default, the attribute preserves the meta-annotation's value: 30 for
 * {@code @Slow}, and for {@code @Slow(limit = 120)} too, as a value equal to the default reads the same as one left
 * out. The attribute closest to the annotated element wins, and the alias target must be reachable through the
 * meta-annotation hierarchy of the declaring annotation, with a compatible return type.</p>
 *
 * <p><b>Aliases within one annotation:</b> omit {@link #annotation()} to declare two attributes of the same
 * annotation as interchangeable:</p>
 *
 * <pre>{@code
 * public @interface Endpoint {
 *     @AliasFor(attribute = "path") String value() default "";
 *     @AliasFor(attribute = "value") String path() default "";
 * }
 * }</pre>
 *
 * <p>Setting either attribute makes both report that value. Both must declare the same type and the same
 * default value, and setting both to different values is an error. Declaring the alias on one side only is
 * enough.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface AliasFor {

    /**
     * The meta-annotation type that declares the overridden attribute. Leave unset (the default) to alias
     * another attribute of the same annotation.
     *
     * @return the target annotation type, or {@code Annotation.class} for "this annotation"
     */
    Class<? extends Annotation> annotation() default Annotation.class;

    /**
     * Name of the overridden attribute. Defaults to the name of the attribute carrying this annotation, which
     * is only meaningful when {@link #annotation()} names a meta-annotation; an alias within the same
     * annotation must name its partner explicitly.
     *
     * @return the target attribute name, or an empty string for "same name"
     */
    String attribute() default "";
}
