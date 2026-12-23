package io.github.pickleflow.reporting;

/**
 * Takes a value, and may throw what a report's writing throws.
 *
 * @param <T> what it takes
 * @since 0.1.0
 */
@FunctionalInterface
public interface ThrowingConsumer<T> {

    /**
     * @param value what it takes
     * @throws Exception if it cannot
     */
    void accept(T value) throws Exception;
}
