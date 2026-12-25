package io.github.pickleflow.config.spring;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.tck.ConfigurationContract;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;

class SpringConfigurationContractTest extends ConfigurationContract {

    @Override
    protected Configuration newConfiguration(Map<String, String> properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("tck", Map.copyOf(properties)));
        return SpringConfiguration.of(environment);
    }
}
