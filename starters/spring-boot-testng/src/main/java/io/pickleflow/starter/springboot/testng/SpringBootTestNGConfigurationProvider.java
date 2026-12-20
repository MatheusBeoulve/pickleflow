package io.pickleflow.starter.springboot.testng;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.runner.core.ConfigurationProvider;

import java.util.Map;

/**
 * Spring Boot TestNG {@link ConfigurationProvider} overriding standalone defaults at priority {@value #PRIORITY}.
 */
@ServiceProvider(ConfigurationProvider.class)
public final class SpringBootTestNGConfigurationProvider implements ConfigurationProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new Spring Boot TestNG configuration provider for {@link java.util.ServiceLoader}. */
    public SpringBootTestNGConfigurationProvider() {}

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public Configuration create(ClassLoader loader, Map<String, String> overrides) {
        return SpringBootTestNGConfiguration.bootstrap(loader, overrides);
    }
}
