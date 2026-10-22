package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.DocString;

/**
 * Specialization of {@link Converter} for trailing Extended Gherkin {@link DocString} step arguments.
 *
 * @param <R> target parameter type
 */
@FunctionalInterface
public interface DocStringConverter<R> extends Converter<DocString, R> {
}
