package io.github.pickleflow.config.micronaut;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.tck.ConfigurationContract;
import io.micronaut.context.env.PropertySource;
import io.micronaut.context.env.PropertySourcePropertyResolver;

import java.util.Map;

class MicronautConfigurationContractTest extends ConfigurationContract {

    @Override
    protected Configuration newConfiguration(Map<String, String> properties) {
        return MicronautConfiguration.of(
                new PropertySourcePropertyResolver(PropertySource.of("tck", Map.copyOf(properties))));
    }
}
