package io.github.pickleflow.config.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only configuration lookup used within executable specification scopes.
 *
 * <p>Every implementation reads text values alike, whatever framework is behind it:</p>
 * <ul>
 *     <li>An empty value is no value: as if the key were absent, though it still hides what a lower layer gives.</li>
 *     <li>Text converts to {@link String} as it is, and, the space around it ignored, to {@link Integer},
 *     {@link Long}, {@link Double}, {@link Boolean} from {@code true}, {@code false}, {@code yes}, {@code no},
 *     {@code on}, {@code off}, {@code 1} or {@code 0} in any case, {@link java.time.Duration} in ISO-8601 (a framework
 *     may read more forms) and {@link java.nio.file.Path}.</li>
 *     <li>A value that does not convert, or a type nothing converts to, fails with a {@link ClassCastException} naming
 *     the key.</li>
 *     <li>A list is the text split at commas, each element trimmed, empty ones left out, and converted as a value
 *     is.</li>
 * </ul>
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
