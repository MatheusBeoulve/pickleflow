package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Configuration} reading its layers in priority order: index {@code 0} takes highest precedence, and a key
 * absent from every layer is absent. With no layers it holds no entries.
 */
final class CompositeConfiguration implements Configuration {

    private final List<Configuration> layers;

    /**
     * @param layers configuration layers ordered from highest to lowest precedence
     */
    CompositeConfiguration(List<Configuration> layers) {
        Objects.requireNonNull(layers, "layers");
        this.layers = layers.isEmpty() ? List.of() : List.copyOf(layers);
    }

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
