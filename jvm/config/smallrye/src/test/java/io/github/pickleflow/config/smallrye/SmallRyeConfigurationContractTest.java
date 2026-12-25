package io.github.pickleflow.config.smallrye;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.tck.ConfigurationContract;

import java.util.Map;

class SmallRyeConfigurationContractTest extends ConfigurationContract {

    @Override
    protected Configuration newConfiguration(Map<String, String> properties) {
        return SmallRyeConfiguration.defaults(getClass().getClassLoader(), properties);
    }
}
