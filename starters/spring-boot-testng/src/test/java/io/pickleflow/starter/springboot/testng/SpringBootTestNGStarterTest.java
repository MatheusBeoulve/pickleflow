package io.pickleflow.starter.springboot.testng;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class SpringBootTestNGStarterTest {

    @Test
    void registersSpringBootTestNGProvidersViaServiceLoader() throws Exception {
        ClassLoader loader = SpringBootTestNGStarterTest.class.getClassLoader();
        assertThat(ServiceLoader.load(ConfigurationProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(SpringBootTestNGConfigurationProvider.class));
        assertThat(ServiceLoader.load(ObjectContainerProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(SpringBootTestNGObjectContainerProvider.class));

        Configuration configuration = new SpringBootTestNGConfigurationProvider()
                .create(loader, Map.of("sample.spring.key", "hello"));
        try {
            assertThat(configuration.get("sample.spring.key", String.class)).contains("hello");
            ObjectContainer container = new SpringBootTestNGObjectContainerProvider().create(configuration, loader);
            assertThat(container).isNotNull();
        } finally {
            if (configuration instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }
    }
}
