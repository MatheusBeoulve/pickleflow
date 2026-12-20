package io.pickleflow.starter.standalone.testng;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class StandaloneTestNGStarterTest {

    @Test
    void registersConfigurationAndObjectContainerProvidersViaServiceLoader() {
        ClassLoader loader = StandaloneTestNGStarterTest.class.getClassLoader();
        assertThat(ServiceLoader.load(ConfigurationProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(StandaloneTestNGConfigurationProvider.class));
        assertThat(ServiceLoader.load(ObjectContainerProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(StandaloneTestNGObjectContainerProvider.class));

        Configuration configuration = new StandaloneTestNGConfigurationProvider()
                .create(loader, Map.of("sample.key", "ok"));
        assertThat(configuration.get("sample.key", String.class)).contains("ok");

        ObjectContainer container = new StandaloneTestNGObjectContainerProvider().create(configuration, loader);
        assertThat(container).isNotNull();
    }
}
