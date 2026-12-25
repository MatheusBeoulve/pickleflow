package io.github.pickleflow.starter.cdi;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.smallrye.SmallRyeConfiguration;
import io.github.pickleflow.injection.cdi.CdiObjectContainer;
import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class CdiStarterTest {

    @Test
    void registersTheCdiContainerOverStandaloneDefaults() {
        ClassLoader loader = CdiStarterTest.class.getClassLoader();

        ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                .findFirst().orElseThrow();
        ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .max(Comparator.comparingInt(ObjectContainerProvider::priority))
                .orElseThrow();

        Configuration config = configProvider.create(loader, Map.of("starter.key", "ok"));
        assertThat(config).isInstanceOf(SmallRyeConfiguration.class);
        assertThat(config.get("starter.key", String.class)).contains("ok");
        assertThat(containerProvider.priority()).isEqualTo(CdiObjectContainerProvider.PRIORITY);
        assertThat(containerProvider.create(config, loader)).isInstanceOf(CdiObjectContainer.class);
    }
}
