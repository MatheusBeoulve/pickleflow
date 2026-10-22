package io.pickleflow.processor.api;

import io.pickleflow.platform.api.Context;

/**
 * General-purpose conversion contract turning a source value {@code T} into a target value {@code R} within the active
 * {@link Context}.
 *
 * <p>Extensions and custom bindings can implement {@code Converter<T, R>} directly for any source/target pair, while
 * {@link ParameterConverter}, {@link DataTableConverter}, {@link DocStringConverter}, and {@link TagConverter}
 * specialize it to cover every input shape an Extended Gherkin feature can supply ({@link String},
 * {@link io.pickleflow.gherkin.model.DataTable}, {@link io.pickleflow.gherkin.model.DocString}, and
 * {@link io.pickleflow.gherkin.model.Tag}).</p>
 *
 * @param <T> source value type
 * @param <R> target converted type
 */
@FunctionalInterface
public interface Converter<T, R> {

    /**
     * Converts {@code value} into an instance of {@code R}.
     *
     * @param value   source input value
     * @param context active workflow context
     * @return converted non-null value
     */
    R convert(T value, Context context);
}
