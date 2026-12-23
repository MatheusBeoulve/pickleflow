package io.github.pickleflow.config.smallrye;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.api.ConfigurationSource;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.util.Locale;
import java.util.Objects;

/**
 * {@link ConfigurationSource} loading {@code .properties} configurations from {@code file:} and {@code classpath:} URIs
 * via SmallRye Config.
 */
@ServiceProvider(ConfigurationSource.class)
public final class SmallRyeConfigurationSource implements ConfigurationSource {

    private static final String CLASSPATH_SCHEME = "classpath";
    private static final String FILE_SCHEME = "file";

    /** Creates a new configuration source instance for {@link java.util.ServiceLoader}. */
    public SmallRyeConfigurationSource() {}

    @Override
    public boolean accepts(URI uri) {
        Objects.requireNonNull(uri, "uri");
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!CLASSPATH_SCHEME.equals(lowerScheme) && !FILE_SCHEME.equals(lowerScheme)) {
            return false;
        }
        String path = uri.getSchemeSpecificPart();
        return path != null && path.toLowerCase(Locale.ROOT).endsWith(".properties");
    }

    @Override
    public Configuration get(URI uri) {
        Objects.requireNonNull(uri, "uri");
        if (!accepts(uri)) {
            throw new IllegalArgumentException("Unsupported configuration URI: " + uri);
        }
        String lowerScheme = uri.getScheme().toLowerCase(Locale.ROOT);
        try {
            URL url = switch (lowerScheme) {
                case FILE_SCHEME -> uri.toURL();
                case CLASSPATH_SCHEME -> resolveClasspathResource(uri);
                default -> throw new IllegalArgumentException("Unsupported configuration URI: " + uri);
            };
            return SmallRyeConfiguration.of(new SmallRyeConfigBuilder()
                    .addDiscoveredConverters()
                    .withSources(new PropertiesConfigSource(url))
                    .build());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed loading configuration from " + uri, e);
        }
    }

    private static URL resolveClasspathResource(URI uri) {
        String raw = uri.getSchemeSpecificPart();
        String resource = raw.startsWith("/") ? raw.substring(1) : raw;
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = SmallRyeConfigurationSource.class.getClassLoader();
        }
        URL url = loader != null ? loader.getResource(resource) : null;
        if (url == null) {
            throw new IllegalArgumentException("Classpath configuration resource not found: " + uri);
        }
        return url;
    }
}
