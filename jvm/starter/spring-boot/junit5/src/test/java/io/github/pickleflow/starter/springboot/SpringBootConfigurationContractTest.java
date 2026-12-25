package io.github.pickleflow.starter.springboot;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.tck.ConfigurationContract;

import java.util.Map;

class SpringBootConfigurationContractTest extends ConfigurationContract {

    @Override
    protected Configuration newConfiguration(Map<String, String> properties) {
        return SpringBootConfiguration.bootstrap(getClass().getClassLoader(), properties);
    }
}
