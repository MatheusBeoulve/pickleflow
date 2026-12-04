package io.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the glue method converting any step argument no {@link ParameterType}, {@link DataTableType} or
 * {@link DocStringType} converts: it takes the argument (the captured text, the {@code DataTable} or the
 * {@code DocString}) and the {@link java.lang.reflect.Type} wanted, and returns the converted value. Typically backed by
 * an object mapper.
 *
 * <pre>{@code
 * @DefaultConverter
 * Object convert(Object from, Type to) {
 *     return mapper.convertValue(from, mapper.constructType(to));
 * }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DefaultConverter {
}
