package io.pickleflow.platform;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.api.ConfigurationSource;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * {@link ConfigurationSource} loading {@code .properties} resources from {@code classpath:} or {@code file:} URIs.
 */
@ServiceProvider(ConfigurationSource.class)
public final class PropertiesConfigurationSource implements ConfigurationSource {

    private final @Nullable ClassLoader classLoader;

    /**
     * Creates a source resolving {@code classpath:} URIs using the context or module class loader.
     */
    public PropertiesConfigurationSource() {
        this.classLoader = null;
    }

    /**
     * Creates a source resolving {@code classpath:} URIs using {@code classLoader}.
     *
     * @param classLoader explicit class loader for resource lookup
     */
    public PropertiesConfigurationSource(ClassLoader classLoader) {
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
    }

    @Override
    public boolean accepts(URI uri) {
        Objects.requireNonNull(uri, "uri");
        String scheme = uri.getScheme();
        if (scheme != null
                && !scheme.equalsIgnoreCase("classpath")
                && !scheme.equalsIgnoreCase("file")) {
            return false;
        }
        @Nullable String path = uri.getPath();
        if (path == null || path.isEmpty()) {
            path = uri.getSchemeSpecificPart();
        }
        return path != null && path.toLowerCase(Locale.ROOT).endsWith(".properties");
    }

    @Override
    public Configuration get(URI uri) {
        Objects.requireNonNull(uri, "uri");
        if (!accepts(uri)) {
            throw new IllegalArgumentException("Unsupported configuration URI: " + uri);
        }
        return PropertiesConfiguration.load(resolveClassLoader(), List.of(uri.toString()));
    }

    private ClassLoader resolveClassLoader() {
        if (classLoader != null) {
            return classLoader;
        }
        @Nullable ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            return tccl;
        }
        @Nullable ClassLoader own = PropertiesConfigurationSource.class.getClassLoader();
        return own != null ? own : ClassLoader.getSystemClassLoader();
    }
}
