package io.github.pickleflow.runner;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.tck.ConfigurationContract;

import java.util.Map;

class RunnerConfigurationsContractTest extends ConfigurationContract {

    @Override
    protected Configuration newConfiguration(Map<String, String> properties) {
        return RunnerConfigurations.defaults(getClass().getClassLoader(), properties, key -> null, key -> null);
    }
}
