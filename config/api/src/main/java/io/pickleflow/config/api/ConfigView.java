package io.pickleflow.config.api;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Read-only typed view over a {@link Configuration}, exposed as {@code #config} in PickleFlow expressions.
 */
public final class ConfigView {

    private final Configuration configuration;

    private ConfigView(Configuration configuration) {
        this.configuration = Objects.requireNonNull(configuration, "configuration");
    }

    /**
     * Wraps {@code configuration} in a {@link ConfigView}.
     *
     * @param configuration backing configuration
     * @return typed configuration view
     */
    public static ConfigView of(Configuration configuration) {
        return new ConfigView(configuration);
    }

    /**
     * Returns whether {@code key} is present in the backing configuration.
     *
     * @param key configuration property key
     * @return {@code true} if a value exists for {@code key}
     */
    public boolean has(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), String.class).isPresent();
    }

    /**
     * Returns the string value for {@code key}, or {@code null} if absent.
     *
     * @param key configuration property key
     * @return string value or {@code null}
     */
    public @Nullable String string(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), String.class).orElse(null);
    }

    /**
     * Returns the string value for {@code key}, or {@code defaultValue} if absent.
     *
     * @param key          configuration property key
     * @param defaultValue fallback value
     * @return resolved string or {@code defaultValue}
     */
    public String string(String key, String defaultValue) {
        Objects.requireNonNull(defaultValue, "defaultValue");
        return configuration.get(Objects.requireNonNull(key, "key"), String.class).orElse(defaultValue);
    }

    /**
     * Returns the integer value for {@code key}, or {@code null} if absent.
     *
     * @param key configuration property key
     * @return integer value or {@code null}
     */
    public @Nullable Integer integer(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), Integer.class).orElse(null);
    }

    /**
     * Returns the integer value for {@code key}, or {@code defaultValue} if absent.
     *
     * @param key          configuration property key
     * @param defaultValue fallback value
     * @return resolved integer or {@code defaultValue}
     */
    public int integer(String key, int defaultValue) {
        return configuration.get(Objects.requireNonNull(key, "key"), Integer.class).orElse(defaultValue);
    }

    /**
     * Returns the long value for {@code key}, or {@code null} if absent.
     *
     * @param key configuration property key
     * @return long value or {@code null}
     */
    public @Nullable Long longValue(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), Long.class).orElse(null);
    }

    /**
     * Returns the long value for {@code key}, or {@code defaultValue} if absent.
     *
     * @param key          configuration property key
     * @param defaultValue fallback value
     * @return resolved long or {@code defaultValue}
     */
    public long longValue(String key, long defaultValue) {
        return configuration.get(Objects.requireNonNull(key, "key"), Long.class).orElse(defaultValue);
    }

    /**
     * Returns the double value for {@code key}, or {@code null} if absent.
     *
     * @param key configuration property key
     * @return double value or {@code null}
     */
    public @Nullable Double doubleValue(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), Double.class).orElse(null);
    }

    /**
     * Returns the double value for {@code key}, or {@code defaultValue} if absent.
     *
     * @param key          configuration property key
     * @param defaultValue fallback value
     * @return resolved double or {@code defaultValue}
     */
    public double doubleValue(String key, double defaultValue) {
        return configuration.get(Objects.requireNonNull(key, "key"), Double.class).orElse(defaultValue);
    }

    /**
     * Returns the boolean value for {@code key}, or {@code null} if absent.
     *
     * @param key configuration property key
     * @return boolean value or {@code null}
     */
    public @Nullable Boolean bool(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), Boolean.class).orElse(null);
    }

    /**
     * Returns the boolean value for {@code key}, or {@code defaultValue} if absent.
     *
     * @param key          configuration property key
     * @param defaultValue fallback value
     * @return resolved boolean or {@code defaultValue}
     */
    public boolean bool(String key, boolean defaultValue) {
        return configuration.get(Objects.requireNonNull(key, "key"), Boolean.class).orElse(defaultValue);
    }

    /**
     * Returns the {@link Duration} value for {@code key}, or {@code null} if absent.
     *
     * @param key configuration property key
     * @return duration value or {@code null}
     */
    public @Nullable Duration duration(String key) {
        return configuration.get(Objects.requireNonNull(key, "key"), Duration.class).orElse(null);
    }

    /**
     * Returns the {@link Duration} value for {@code key}, or {@code defaultValue} if absent.
     *
     * @param key          configuration property key
     * @param defaultValue fallback value
     * @return resolved duration or {@code defaultValue}
     */
    public Duration duration(String key, Duration defaultValue) {
        Objects.requireNonNull(defaultValue, "defaultValue");
        return configuration.get(Objects.requireNonNull(key, "key"), Duration.class).orElse(defaultValue);
    }

    /**
     * Returns the string list for {@code key}, or an empty list if absent.
     *
     * @param key configuration property key
     * @return unmodifiable string list
     */
    public List<String> list(String key) {
        return configuration.getList(Objects.requireNonNull(key, "key"), String.class);
    }

    @Override
    public String toString() {
        return "ConfigView";
    }
}
