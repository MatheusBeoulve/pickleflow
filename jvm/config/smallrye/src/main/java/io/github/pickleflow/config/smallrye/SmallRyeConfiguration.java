package io.github.pickleflow.config.smallrye;

import io.github.pickleflow.config.api.Configuration;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.common.MapBackedConfigSource;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.eclipse.microprofile.config.spi.Converter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link Configuration} backed by {@link SmallRyeConfig}.
 *
 * <p>The {@link #defaults(ClassLoader, Map)} factory layers configuration in increasing precedence:
 * {@code META-INF/microprofile-config.properties}, {@code pickleflow.properties},
 * profile-specific {@code pickleflow-<profile>.properties} (when {@code pickleflow.profile} is set),
 * environment variables, system properties, and explicit override maps.</p>
 */
public final class SmallRyeConfiguration implements Configuration {

    /** Configuration key selecting an optional {@code pickleflow-<profile>.properties} file. */
    public static final String PROFILE_KEY = "pickleflow.profile";

    private static final String PICKLEFLOW_PROPERTIES = "pickleflow.properties";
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
        addClasspathProperties(loader, PICKLEFLOW_PROPERTIES, PICKLEFLOW_PROPERTIES_ORDINAL, extra);
        if (!overrides.isEmpty()) {
            extra.add(new MapBackedConfigSource("pickleflow-overrides", Map.copyOf(overrides), OVERRIDES_ORDINAL) {});
        }
        builder.withSources(extra);
        SmallRyeConfig base = builder.build();
        Optional<String> profile = base.getOptionalValue(PROFILE_KEY, String.class)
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

    /**
     * {@inheritDoc}
     *
     * <p>An empty value is no value, as SmallRye has it. A {@link Boolean} is read from {@code true}, {@code yes},
     * {@code on}, {@code 1} and their opposites only, where SmallRye would read any other text as {@code false}.</p>
     */
    @Override
    public <T> Optional<T> get(String key, Class<T> clazz) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(clazz, "clazz");
        return text(key, clazz).map(text -> convert(key, text, clazz));
    }

    /**
     * {@inheritDoc}
     *
     * <p>The value is split as SmallRye splits it, at commas not escaped with a backslash; each element is trimmed,
     * empty ones are left out, and the others are converted as {@link #get} converts a value.</p>
     */
    @Override
    public <T> List<T> getList(String key, Class<T> elementType) throws ClassCastException {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(elementType, "elementType");
        List<String> elements;
        try {
            elements = config.getOptionalValues(key, String.class, ArrayList::new).orElse(new ArrayList<>());
        } catch (IllegalArgumentException | NoSuchElementException e) {
            throw conversionFailure(key, elementType, e);
        }
        List<T> values = new ArrayList<>(elements.size());
        for (String element : elements) {
            String trimmed = element.trim();
            if (!trimmed.isEmpty()) {
                values.add(convert(key, trimmed, elementType));
            }
        }
        return List.copyOf(values);
    }

    private Optional<String> text(String key, Class<?> targetType) {
        try {
            return config.getOptionalValue(key, String.class);
        } catch (IllegalArgumentException | NoSuchElementException e) {
            throw conversionFailure(key, targetType, e);
        }
    }

    private <T> T convert(String key, String text, Class<T> type) {
        if (type == String.class) {
            return type.cast(text);
        }
        String trimmed = text.trim();
        if (type == Boolean.class) {
            return type.cast(parseBoolean(key, trimmed));
        }
        Object value;
        try {
            // fails for a type SmallRye has no converter for; MicroProfile converters may give null, which SmallRye
            // hands back as is: held as theirs, not as a converter to this type, whose values are never null
            Converter<?> converter = config.requireConverter(type);
            value = converter.convert(trimmed);
        } catch (IllegalArgumentException | NoSuchElementException e) {
            throw conversionFailure(key, type, e);
        }
        if (value == null) {
            throw new ClassCastException("Cannot convert configuration key '" + key + "' to " + type.getName()
                    + ": '" + trimmed + "' converts to nothing");
        }
        return type.cast(value);
    }

    private static Boolean parseBoolean(String key, String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "1" -> Boolean.TRUE;
            case "false", "no", "off", "0" -> Boolean.FALSE;
            default -> throw new ClassCastException(
                    "Cannot convert configuration key '" + key + "' to java.lang.Boolean: '" + text + "'");
        };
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
