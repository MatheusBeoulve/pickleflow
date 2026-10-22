package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.DataTable;

/**
 * Specialization of {@link Converter} for trailing Gherkin {@link DataTable} step arguments.
 *
 * @param <R> target parameter type
 */
@FunctionalInterface
public interface DataTableConverter<R> extends Converter<DataTable, R> {
}
