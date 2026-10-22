package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * {@link Configuration} implementation backed by layered {@code .properties} resources.
 */
public final class PropertiesConfiguration implements Configuration {

    private final Map<String, String> entries;

    private PropertiesConfiguration(Map<String, String> entries) {
        this.entries = entries.isEmpty() ? Map.of() : Map.copyOf(entries);
    }

    /**
     * Loads properties from {@code configUris} in declaration order (later entries override earlier ones).
     *
     * @param classLoader class loader used to resolve {@code classpath:} URIs
     * @param configUris  configuration URIs ({@code classpath:...} or {@code file:...})
     * @return immutable configuration snapshot
     */
    public static PropertiesConfiguration load(ClassLoader classLoader, List<String> configUris) {
        Objects.requireNonNull(classLoader, "classLoader");
        Objects.requireNonNull(configUris, "configUris");
        Map<String, String> merged = new LinkedHashMap<>();
        for (String uri : configUris) {
            Properties props = readProperties(classLoader, uri);
            for (String key : props.stringPropertyNames()) {
                String value = props.getProperty(key);
                if (value != null) {
                    merged.put(key, value);
                }
            }
        }
        return new PropertiesConfiguration(merged);
    }

    /**
     * Creates a configuration backed by {@code entries}.
     *
     * @param entries base configuration entries
     * @return immutable configuration snapshot
     */
    public static PropertiesConfiguration of(Map<String, String> entries) {
        Objects.requireNonNull(entries, "entries");
        return new PropertiesConfiguration(entries);
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        String raw = entries.get(key);
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(convert(raw.trim(), clazz));
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        String raw = entries.get(key);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] parts = raw.split(",", -1);
        List<T> result = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(convert(trimmed, elementType));
            }
        }
        return List.copyOf(result);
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

    private static Properties readProperties(ClassLoader classLoader, String location) {
        Properties props = new Properties();
        try (@Nullable InputStream in = openStream(classLoader, location)) {
            if (in == null) {
                throw new IllegalStateException("Configuration resource not found: " + location);
            }
            props.load(in);
            return props;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load configuration from " + location, e);
        }
    }

    private static @Nullable InputStream openStream(ClassLoader classLoader, String location) throws IOException {
        if (location.startsWith("classpath:")) {
            String resource = location.substring("classpath:".length());
            if (resource.startsWith("/")) {
                resource = resource.substring(1);
            }
            return classLoader.getResourceAsStream(resource);
        }
        if (location.startsWith("file:")) {
            return Files.newInputStream(Path.of(URI.create(location)));
        }
        Path path = Path.of(location);
        if (Files.exists(path)) {
            return Files.newInputStream(path);
        }
        return classLoader.getResourceAsStream(location);
    }
}
