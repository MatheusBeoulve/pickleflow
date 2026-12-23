package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Transposes the step's {@link io.github.pickleflow.gherkin.model.DataTable DataTable} (rows become columns) before
 * converting it into the annotated parameter, for tables written with their headers down the first column. A trailing
 * step parameter annotated with {@code @Transpose} always expects a DataTable, whether converted by a
 * {@link DataTableType}, handled by a {@link DefaultConverter}, or passed as {@code DataTable}.
 *
 * <pre>{@code
 * record Customer(String name, String email) {}
 *
 * @Step("a customer")
 * void customer(@Transpose Customer customer) { ... }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.PARAMETER)
public @interface Transpose {
}
