package io.github.pickleflow.config.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only configuration lookup used within executable specification scopes.
 */
public interface Configuration {

    /**
     * Returns the value associated with {@code key}, converted to {@code clazz} if necessary, or empty when absent.
     *
     * @param key   configuration key
     * @param clazz expected value type
     * @param <T>   expected value type
     * @return the value if present, or empty
     * @throws ClassCastException if the key is present but cannot be converted or cast to {@code clazz}
     */
    <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException;

    /**
     * Returns the value associated with {@code key}, converted to {@code clazz} if necessary, or {@code defaultValue}
     * when absent.
     *
     * @param key          configuration key
     * @param clazz        expected value type
     * @param defaultValue fallback value returned when {@code key} is absent
     * @param <T>          expected value type
     * @return the configured value if present, or {@code defaultValue}
     * @throws ClassCastException if the key is present but cannot be converted or cast to {@code clazz}
     */
    default <T> T getOrDefault(String key, Class<T> clazz, T defaultValue) throws ClassCastException {
        Objects.requireNonNull(defaultValue, "defaultValue");
        return get(key, clazz).orElse(defaultValue);
    }

    /**
     * Returns the list of values associated with {@code key}, converted to {@code elementType} if necessary, or an
     * empty list when absent.
     *
     * @param key         configuration key
     * @param elementType expected element type
     * @param <T>         expected element type
     * @return immutable list of values, or an empty list if absent
     * @throws ClassCastException if the key is present but an entry cannot be converted or cast to {@code elementType}
     */
    <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException;
}
