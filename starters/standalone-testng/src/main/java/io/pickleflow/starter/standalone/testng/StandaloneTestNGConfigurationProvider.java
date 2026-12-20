package io.pickleflow.starter.standalone.testng;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.smallrye.SmallRyeConfiguration;
import io.pickleflow.runner.core.ConfigurationProvider;

import java.util.Map;

/**
 * Default standalone TestNG {@link ConfigurationProvider} backed by {@link SmallRyeConfiguration}.
 */
@ServiceProvider(ConfigurationProvider.class)
public final class StandaloneTestNGConfigurationProvider implements ConfigurationProvider {

    /** Creates a new standalone TestNG configuration provider for {@link java.util.ServiceLoader}. */
    public StandaloneTestNGConfigurationProvider() {}

    @Override
    public Configuration create(ClassLoader loader, Map<String, String> overrides) {
        return SmallRyeConfiguration.defaults(loader, overrides);
    }
}
