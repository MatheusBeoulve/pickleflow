package io.pickleflow.processor.api;

/**
 * Specialization of {@link Converter} for scalar text arguments captured from a Gherkin step expression or regex.
 *
 * @param <R> target parameter type
 */
@FunctionalInterface
public interface ParameterConverter<R> extends Converter<String, R> {
}
