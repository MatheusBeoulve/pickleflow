package io.github.pickleflow.starter.micronaut;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.tck.ConfigurationContract;

import java.util.Map;

class MicronautApplicationConfigurationContractTest extends ConfigurationContract {

    @Override
    protected Configuration newConfiguration(Map<String, String> properties) {
        return MicronautApplicationConfiguration.bootstrap(getClass().getClassLoader(), properties);
    }
}
