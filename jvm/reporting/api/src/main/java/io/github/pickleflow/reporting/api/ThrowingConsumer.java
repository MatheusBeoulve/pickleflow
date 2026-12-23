package io.github.pickleflow.reporting.api;

/**
 * Consumer operation that may throw a checked {@link Exception}.
 *
 * @param <T> consumed value type
 */
@FunctionalInterface
public interface ThrowingConsumer<T> {

    /**
     * Performs this operation on {@code value}.
     *
     * @param value input value
     * @throws Exception if processing fails
     */
    void accept(T value) throws Exception;
}
