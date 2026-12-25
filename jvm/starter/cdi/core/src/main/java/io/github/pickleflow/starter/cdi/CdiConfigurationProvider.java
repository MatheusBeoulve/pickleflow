package io.github.pickleflow.starter.cdi;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.smallrye.SmallRyeConfiguration;
import io.github.pickleflow.runner.ConfigurationProvider;

import java.util.Map;

/**
 * The CDI starter's {@link ConfigurationProvider}, backed by {@link SmallRyeConfiguration}, the MicroProfile Config
 * implementation CDI applications commonly read.
 */
@ServiceProvider(ConfigurationProvider.class)
public final class CdiConfigurationProvider implements ConfigurationProvider {

    /** Creates a new CDI configuration provider for {@link java.util.ServiceLoader}. */
    public CdiConfigurationProvider() {}

    @Override
    public Configuration create(ClassLoader loader, Map<String, String> overrides) {
        return SmallRyeConfiguration.defaults(loader, overrides);
    }
}
