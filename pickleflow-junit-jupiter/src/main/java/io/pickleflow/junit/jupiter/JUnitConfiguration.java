package io.pickleflow.junit.jupiter;

import io.pickleflow.config.api.Configuration;
import org.junit.platform.engine.ConfigurationParameters;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Configuration} view backed by JUnit Platform {@link ConfigurationParameters}.
 */
final class JUnitConfiguration implements Configuration {

    private final ConfigurationParameters parameters;

    JUnitConfiguration(ConfigurationParameters parameters) {
        this.parameters = Objects.requireNonNull(parameters, "parameters");
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        Optional<String> raw = parameters.get(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(convert(raw.get().trim(), clazz));
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        Optional<String> rawOpt = parameters.get(key);
        if (rawOpt.isEmpty() || rawOpt.get().isBlank()) {
            return List.of();
        }
        String[] parts = rawOpt.get().split(",", -1);
        List<T> result = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(convert(trimmed, elementType));
            }
        }
        return result.isEmpty() ? List.of() : List.copyOf(result);
    }

    private static <T> T convert(String raw, Class<T> clazz) {
        Object value;
        if (clazz == String.class) {
            value = raw;
        } else if (clazz == Integer.class || clazz == int.class) {
            value = Integer.valueOf(raw);
        } else if (clazz == Long.class || clazz == long.class) {
            value = Long.valueOf(raw);
        } else if (clazz == Boolean.class || clazz == boolean.class) {
            value = Boolean.valueOf(raw);
        } else if (clazz == Double.class || clazz == double.class) {
            value = Double.valueOf(raw);
        } else {
            throw new IllegalArgumentException("Unsupported configuration value type: " + clazz.getName());
        }
        return clazz.cast(value);
    }
}
