package io.github.pickleflow.starter.standalone;

import com.google.inject.AbstractModule;
import com.google.inject.Module;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.config.smallrye.SmallRyeConfiguration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class StandaloneStarterTest {

    @Test
    void registersAllStandaloneProvidersAtDefaultPriority() {
        ClassLoader loader = StandaloneStarterTest.class.getClassLoader();

        ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                .findFirst().orElseThrow();
        ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                .findFirst().orElseThrow();

        assertThat(configProvider.priority()).isZero();
        assertThat(containerProvider.priority()).isZero();

        Configuration config = configProvider.create(loader, Map.of("starter.key", "ok"));
        assertThat(config).isInstanceOf(SmallRyeConfiguration.class);
        assertThat(config.get("starter.key", String.class)).contains("ok");
        assertThat(containerProvider.create(config, loader)).isInstanceOf(GuiceObjectContainer.class);
    }

    @Test
    void bindsTheGuiceModulesRegisteredAsServices(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(Module.class.getName()), DirectServiceModule.class.getName() + "\n");

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, StandaloneStarterTest.class.getClassLoader())) {
            ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                    .findFirst().orElseThrow();
            ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                    .findFirst().orElseThrow();

            Configuration config = configProvider.create(loader, Map.of());
            ObjectContainer container = containerProvider.create(config, loader);

            try (Lifetime run = container.open("run")) {
                assertThat(run.getInstance(Direct.class).value()).isEqualTo("from-module");
            }
        }
    }

    /** What the direct module binds. */
    public record Direct(String value) {}

    /** Direct Guice Module discovered via ServiceLoader. */
    public static final class DirectServiceModule extends AbstractModule {
        @Override
        protected void configure() {
            bind(Direct.class).toInstance(new Direct("from-module"));
        }
    }
}
