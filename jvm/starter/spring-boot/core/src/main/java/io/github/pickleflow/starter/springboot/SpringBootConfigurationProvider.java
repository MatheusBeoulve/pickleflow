package io.github.pickleflow.starter.springboot;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.runner.core.ConfigurationProvider;

import java.util.Map;

/**
 * Spring Boot {@link ConfigurationProvider} overriding standalone defaults at priority {@value #PRIORITY}.
 */
@ServiceProvider(ConfigurationProvider.class)
public final class SpringBootConfigurationProvider implements ConfigurationProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new Spring Boot configuration provider for {@link java.util.ServiceLoader}. */
    public SpringBootConfigurationProvider() {}

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public Configuration create(ClassLoader loader, Map<String, String> overrides) {
        return SpringBootConfiguration.bootstrap(loader, overrides);
    }
}
