package io.pickleflow.config.smallrye;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.api.Configurations;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.common.MapBackedConfigSource;
import org.eclipse.microprofile.config.spi.ConfigSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Configuration} backed by {@link SmallRyeConfig}.
 *
 * <p>The {@link #defaults(ClassLoader, Map)} factory layers configuration in increasing precedence:
 * {@code META-INF/microprofile-config.properties}, {@code junit-platform.properties}, {@code pickleflow.properties},
 * profile-specific {@code pickleflow-<profile>.properties} (when {@code pickleflow.profile} is set),
 * environment variables, system properties, and explicit override maps.</p>
 */
public final class SmallRyeConfiguration implements Configuration {

    private static final int JUNIT_PROPERTIES_ORDINAL = 250;
    private static final int PICKLEFLOW_PROPERTIES_ORDINAL = 260;
    private static final int PROFILE_PROPERTIES_ORDINAL = 270;
    private static final int OVERRIDES_ORDINAL = 500;

    private final SmallRyeConfig config;

    private SmallRyeConfiguration(SmallRyeConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * Wraps an existing {@link SmallRyeConfig} instance.
     *
     * @param config backing SmallRye config
     * @return configuration backed by {@code config}
     */
    public static SmallRyeConfiguration of(SmallRyeConfig config) {
        return new SmallRyeConfiguration(config);
    }

    /**
     * Builds a layered {@link SmallRyeConfiguration} from default sources, classpath properties files, and overrides.
     *
     * @param loader    class loader used to discover classpath property resources
     * @param overrides highest-precedence configuration entries
     * @return layered configuration
     */
    public static SmallRyeConfiguration defaults(ClassLoader loader, Map<String, String> overrides) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(overrides, "overrides");
        SmallRyeConfigBuilder builder = new SmallRyeConfigBuilder()
                .forClassLoader(loader)
                .addDefaultSources()
                .addDiscoveredConverters();
        List<ConfigSource> extra = new ArrayList<>();
        addClasspathProperties(loader, Configurations.JUNIT_PLATFORM_PROPERTIES, JUNIT_PROPERTIES_ORDINAL, extra);
        addClasspathProperties(loader, Configurations.PICKLEFLOW_PROPERTIES, PICKLEFLOW_PROPERTIES_ORDINAL, extra);
        if (!overrides.isEmpty()) {
            extra.add(new MapBackedConfigSource("pickleflow-overrides", Map.copyOf(overrides), OVERRIDES_ORDINAL) {});
        }
        builder.withSources(extra);
        SmallRyeConfig base = builder.build();
        Optional<String> profile = base.getOptionalValue(Configurations.PROFILE_KEY, String.class)
                .map(String::trim)
                .filter(value -> !value.isEmpty());
        if (profile.isEmpty()) {
            return new SmallRyeConfiguration(base);
        }
        String profileResource = "pickleflow-" + profile.get() + ".properties";
        List<ConfigSource> profileSources = new ArrayList<>();
        addClasspathProperties(loader, profileResource, PROFILE_PROPERTIES_ORDINAL, profileSources);
        if (profileSources.isEmpty()) {
            return new SmallRyeConfiguration(base);
        }
        SmallRyeConfigBuilder withProfile = new SmallRyeConfigBuilder()
                .forClassLoader(loader)
                .addDefaultSources()
                .addDiscoveredConverters()
                .withSources(extra)
                .withSources(profileSources);
        return new SmallRyeConfiguration(withProfile.build());
    }

    /**
     * Returns the underlying {@link SmallRyeConfig}.
     *
     * @return backing SmallRye config
     */
    public SmallRyeConfig unwrap() {
        return config;
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        try {
            return config.getOptionalValue(key, clazz);
        } catch (IllegalArgumentException | NoSuchElementException e) {
            throw conversionFailure(key, clazz, e);
        }
    }

    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        try {
            Optional<List<T>> values = config.getOptionalValues(key, elementType, ArrayList::new);
            return values.map(List::copyOf).orElse(List.of());
        } catch (IllegalArgumentException | NoSuchElementException e) {
            throw conversionFailure(key, elementType, e);
        }
    }

    private static ClassCastException conversionFailure(String key, Class<?> targetType, Throwable cause) {
        ClassCastException failure = new ClassCastException(
                "Cannot convert configuration key '" + key + "' to " + targetType.getName() + ": " + cause.getMessage());
        failure.initCause(cause);
        return failure;
    }

    private static void addClasspathProperties(ClassLoader loader, String resource, int ordinal,
                                               List<ConfigSource> sources) {
        try {
            Enumeration<URL> urls = loader.getResources(resource);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                sources.add(new PropertiesConfigSource(url, ordinal));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed reading classpath properties '" + resource + "'", e);
        }
    }
}
