package io.pickleflow.config.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only configuration lookup used within executable specification scopes.
 */
public interface Configuration {

    /**
     * Returns an empty {@link Configuration} with no entries.
     *
     * @return empty configuration singleton
     */
    static Configuration empty() {
        return EmptyConfigurationHolder.INSTANCE;
    }

    /**
     * Composes {@code layers} in priority order where index {@code 0} takes highest precedence.
     *
     * @param layers configuration layers ordered from highest to lowest precedence
     * @return composite configuration delegating across {@code layers}
     */
    static Configuration composite(Configuration... layers) {
        Objects.requireNonNull(layers, "layers");
        return composite(List.of(layers));
    }

    /**
     * Composes {@code layers} in priority order where index {@code 0} takes highest precedence.
     *
     * @param layers configuration layers ordered from highest to lowest precedence
     * @return composite configuration delegating across {@code layers}
     */
    static Configuration composite(List<Configuration> layers) {
        Objects.requireNonNull(layers, "layers");
        List<Configuration> flattened = new ArrayList<>(layers.size());
        for (Configuration layer : layers) {
            Objects.requireNonNull(layer, "layer");
            if (layer == EmptyConfigurationHolder.INSTANCE) {
                continue;
            }
            if (layer instanceof CompositeConfiguration nested) {
                flattened.addAll(nested.layers());
            } else {
                flattened.add(layer);
            }
        }
        if (flattened.isEmpty()) {
            return empty();
        }
        if (flattened.size() == 1) {
            return flattened.get(0);
        }
        return new CompositeConfiguration(List.copyOf(flattened));
    }

    /**
     * Returns a {@link Configuration} that checks {@code this} configuration first and falls back to
     * {@code fallback} when a key is absent.
     *
     * @param fallback lower-precedence fallback configuration
     * @return layered configuration
     */
    default Configuration withFallback(Configuration fallback) {
        Objects.requireNonNull(fallback, "fallback");
        return composite(this, fallback);
    }

    /**
     * Returns the value associated with {@code key}, converted to {@code clazz} if necessary, or {@code defaultValue}
     * when absent.
     *
     * @param key          configuration key
     * @param clazz        expected value type
     * @param defaultValue fallback value when absent
     * @param <T>          expected value type
     * @return resolved value or {@code defaultValue}
     * @throws ClassCastException if the key is present but cannot be converted or cast to {@code clazz}
     */
    default <T> T getOrDefault(String key, Class<T> clazz, T defaultValue) throws ClassCastException {
        Objects.requireNonNull(defaultValue, "defaultValue");
        return get(key, clazz).orElse(defaultValue);
    }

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

final class EmptyConfigurationHolder {

    static final Configuration INSTANCE = new Configuration() {
        @Override
        public <T> Optional<T> get(String key, Class<T> clazz) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(clazz, "clazz");
            return Optional.empty();
        }

        @Override
        public <T> List<T> getList(String key, Class<T> elementType) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(elementType, "elementType");
            return List.of();
        }
    };

    private EmptyConfigurationHolder() {}
}

record CompositeConfiguration(List<Configuration> layers) implements Configuration {

    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        for (Configuration layer : layers) {
            Optional<T> value = layer.get(key, clazz);
            if (value.isPresent()) {
                return value;
            }
        }
        return Optional.empty();
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        for (Configuration layer : layers) {
            List<T> values = layer.getList(key, elementType);
            if (!values.isEmpty()) {
                return values;
            }
        }
        return List.of();
    }
}
