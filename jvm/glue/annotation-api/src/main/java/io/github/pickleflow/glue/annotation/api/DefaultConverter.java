package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the glue method converting any step argument no {@link ParameterType}, {@link DataTableType} or
 * {@link DocStringType} converts: it takes the argument (the captured value, the
 * {@link io.github.pickleflow.gherkin.model.DataTable DataTable}, or the
 * {@link io.github.pickleflow.gherkin.model.DocString DocString}, whose content type can choose how its body is read) and the
 * {@link java.lang.reflect.Type} wanted, and returns the converted value. Typically backed by an object mapper. The
 * captures of built-in parameter types, such as {@code {int}}, become the types they declare without it.
 *
 * <p>When a {@code @DefaultConverter} is visible (visibility across packages and build modules follows {@link Glue}),
 * any step method declaring one trailing parameter beyond its pattern captures accepts either a DataTable or a
 * DocString, unless narrowed by {@link io.github.pickleflow.gherkin.model.DataTable DataTable},
 * {@link io.github.pickleflow.gherkin.model.DocString DocString}, {@link Transpose}, or a {@link DataTableType} /
 * {@link DocStringType} converter. At most one glue method is the default converter; two are an error. An instance
 * method runs on the glue object of the scenario's lifetime, as the steps do; a static method needs none.</p>
 *
 * <pre>{@code
 * @DefaultConverter
 * Object convert(Object from, Type to) {
 *     return mapper.convertValue(from, mapper.constructType(to));
 * }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DefaultConverter {
}
