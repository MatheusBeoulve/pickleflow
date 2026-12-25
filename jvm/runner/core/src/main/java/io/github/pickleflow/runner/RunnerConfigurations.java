package io.github.pickleflow.runner;

import io.github.pickleflow.config.api.Configuration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;

/**
 * Pure-JDK factories and helpers for layered {@link Configuration} instances used during runner bootstrap and
 * fallback configuration when no {@link ConfigurationProvider} is registered.
 */
public final class RunnerConfigurations {

    /** Default classpath properties file for PickleFlow configuration. */
    public static final String PICKLEFLOW_PROPERTIES = "pickleflow.properties";
    /** Configuration key selecting an optional profile-specific {@code pickleflow-<profile>.properties} file. */
    public static final String PROFILE_KEY = "pickleflow.profile";

    private RunnerConfigurations() {}

    /**
     * Converts a dotted or hyphenated configuration key into its conventional uppercase environment variable name by
     * replacing every character outside {@code [A-Za-z0-9]} with {@code _} and uppercasing with {@link Locale#ROOT}.
     *
     * @param key configuration key
     * @return normalized environment variable name
     */
    public static String toEnvironmentVariable(String key) {
        Objects.requireNonNull(key, "key");
        StringBuilder normalized = new StringBuilder(key.length());
        for (int i = 0; i < key.length(); i++) {
            char ch = key.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) {
                normalized.append(ch);
            } else {
                normalized.append('_');
            }
        }
        return normalized.toString().toUpperCase(Locale.ROOT);
    }

    /**
     * Returns an immutable {@link Configuration} backed by the given string map.
     *
     * @param values key/value entries
     * @return map-backed configuration
     */
    public static Configuration ofMap(Map<String, String> values) {
        Objects.requireNonNull(values, "values");
        Map<String, String> copy = Map.copyOf(values);
        return new ResolvedConfiguration(key -> copy.containsKey(key) ? Optional.of(copy.get(key)) : Optional.empty());
    }

    /**
     * Builds a layered {@link Configuration} using the process system properties and environment variables.
     *
     * @param loader    class loader used to discover classpath property resources
     * @param overrides highest-precedence configuration entries
     * @return layered configuration
     */
    public static Configuration defaults(ClassLoader loader, Map<String, String> overrides) {
        return defaults(loader, overrides, System::getProperty, System::getenv);
    }

    /**
     * Builds a layered {@link Configuration} in increasing precedence:
     * <ol>
     *     <li>{@value #PICKLEFLOW_PROPERTIES} on the classpath</li>
     *     <li>{@code pickleflow-<profile>.properties} on the classpath when {@value #PROFILE_KEY} is set</li>
     *     <li>Environment variables (exact key or normalized via {@link #toEnvironmentVariable(String)})</li>
     *     <li>System properties</li>
     *     <li>Explicit {@code overrides} map (blank overrides shadow lower layers)</li>
     * </ol>
     *
     * @param loader           class loader used to discover classpath property resources
     * @param overrides        highest-precedence configuration entries
     * @param systemProperties lookup function for system properties
     * @param environment      lookup function for environment variables
     * @return layered configuration
     */
    public static Configuration defaults(ClassLoader loader,
                                         Map<String, String> overrides,
                                         Function<String, @Nullable String> systemProperties,
                                         Function<String, @Nullable String> environment) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");
        Objects.requireNonNull(systemProperties, "systemProperties");
        Objects.requireNonNull(environment, "environment");

        Map<String, String> overrideCopy = Map.copyOf(overrides);
        Map<String, String> fileValues = new LinkedHashMap<>();
        loadClasspathProperties(loader, PICKLEFLOW_PROPERTIES, fileValues);

        resolveRaw(PROFILE_KEY, overrideCopy, systemProperties, environment, fileValues)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .ifPresent(profile -> loadClasspathProperties(
                        loader, "pickleflow-" + profile + ".properties", fileValues));

        Map<String, String> immutableFiles = Map.copyOf(fileValues);
        return new ResolvedConfiguration(
                key -> resolveRaw(key, overrideCopy, systemProperties, environment, immutableFiles));
    }

    private static Optional<String> resolveRaw(String key,
                                               Map<String, String> overrides,
                                               Function<String, @Nullable String> systemProperties,
                                               Function<String, @Nullable String> environment,
                                               Map<String, String> fileValues) {
        if (overrides.containsKey(key)) {
            return Optional.of(overrides.get(key));
        }
        String systemProperty = systemProperties.apply(key);
        if (systemProperty != null) {
            return Optional.of(systemProperty);
        }
        String exactEnv = environment.apply(key);
        if (exactEnv != null) {
            return Optional.of(exactEnv);
        }
        String normalizedEnvKey = toEnvironmentVariable(key);
        if (!normalizedEnvKey.equals(key)) {
            String normalizedEnv = environment.apply(normalizedEnvKey);
            if (normalizedEnv != null) {
                return Optional.of(normalizedEnv);
            }
        }
        return Optional.ofNullable(fileValues.get(key));
    }

    private static void loadClasspathProperties(ClassLoader loader, String resource, Map<String, String> target) {
        try {
            Enumeration<URL> urls = loader.getResources(resource);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                Properties props = new Properties();
                try (InputStream in = url.openStream();
                     InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    props.load(reader);
                }
                for (String key : props.stringPropertyNames()) {
                    target.put(key, props.getProperty(key));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed reading classpath properties '" + resource + "'", e);
        }
    }

    private static <T> T convert(String key, String raw, Class<T> clazz) {
        if (clazz == String.class) {
            return clazz.cast(raw);
        }
        String trimmed = raw.trim();
        try {
            if (clazz == Integer.class) {
                return clazz.cast(Integer.valueOf(trimmed));
            }
            if (clazz == Long.class) {
                return clazz.cast(Long.valueOf(trimmed));
            }
            if (clazz == Double.class) {
                return clazz.cast(Double.valueOf(trimmed));
            }
            if (clazz == Boolean.class) {
                return clazz.cast(parseBoolean(trimmed));
            }
            if (clazz == Duration.class) {
                return clazz.cast(Duration.parse(trimmed));
            }
            if (clazz == Path.class) {
                return clazz.cast(Path.of(trimmed));
            }
        } catch (IllegalArgumentException | DateTimeParseException e) {
            ClassCastException failure = new ClassCastException(
                    "Cannot convert configuration key '" + key + "' to " + clazz.getName() + ": " + e.getMessage());
            failure.initCause(e);
            throw failure;
        }
        throw new ClassCastException(
                "Cannot convert configuration key '" + key + "': unsupported type " + clazz.getName());
    }

    /** Reads {@code true}, {@code yes}, {@code on}, {@code 1} and their opposites in any case; nothing else. */
    private static Boolean parseBoolean(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "1" -> Boolean.TRUE;
            case "false", "no", "off", "0" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException("not a boolean: '" + text + "'");
        };
    }

    private static final class ResolvedConfiguration implements Configuration {

        private final Function<String, Optional<String>> resolver;

        private ResolvedConfiguration(Function<String, Optional<String>> resolver) {
            this.resolver = resolver;
        }

        @Override
        public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(clazz, "clazz");
            // an empty value is no value: it still hides a lower layer's
            return resolver.apply(key).filter(raw -> !raw.isEmpty()).map(raw -> convert(key, raw, clazz));
        }

        @Override
        public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(elementType, "elementType");
            Optional<String> raw = resolver.apply(key);
            if (raw.isEmpty() || raw.get().trim().isEmpty()) {
                return List.of();
            }
            String[] parts = raw.get().split(",", -1);
            List<T> result = new ArrayList<>(parts.length);
            for (String part : parts) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(convert(key, trimmed, elementType));
                }
            }
            return List.copyOf(result);
        }
    }
}
