package io.github.pickleflow.starter.micronaut;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.injection.micronaut.ScenarioScoped;
import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import io.micronaut.context.ApplicationContextBuilder;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class MicronautStarterTest {

    /** Customizer verifying ApplicationContextBuilderCustomizer discovery. */
    public static final class PropertyCustomizer implements ApplicationContextBuilderCustomizer {
        @Override
        public void customize(ApplicationContextBuilder builder, ClassLoader loader, Map<String, String> overrides) {
            builder.properties(Map.of("customizer.added", "from-spi"));
        }
    }

    @ScenarioScoped
    static class ScenarioState {
        private static final AtomicInteger SEQUENCE = new AtomicInteger();
        private final int id = SEQUENCE.incrementAndGet();

        int id() {
            return id;
        }
    }

    @Singleton
    @Named("greeter")
    static class GreeterService {
        String greet(String name) {
            return "hello-" + name;
        }
    }

    @Test
    @SuppressWarnings("try")
    void registersPriorityProvidersStartsMicronautAndScopesBeans() {
        ClassLoader loader = MicronautStarterTest.class.getClassLoader();

        ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                .findFirst().orElseThrow();
        ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                .findFirst().orElseThrow();

        assertThat(configProvider.priority()).isEqualTo(100);
        assertThat(containerProvider.priority()).isEqualTo(100);

        Configuration config = configProvider.create(loader, Map.of(
                MicronautApplicationConfiguration.ENVIRONMENTS_KEY, "dev, ,test",
                "app.env", "micronaut-test"
        ));
        assertThat(config).isInstanceOf(MicronautApplicationConfiguration.class);
        assertThat(config.get("app.env", String.class)).contains("micronaut-test");
        assertThat(config.get("app.utf8", String.class)).contains("Olá PickleFlow");
        assertThat(((MicronautApplicationConfiguration) config).context().getEnvironment().getActiveNames())
                .contains("dev", "test");

        ObjectContainer objects = containerProvider.create(config, loader);
        assertThat(objects).isInstanceOf(MicronautObjectContainer.class);

        try (Lifetime run = objects.open("run");
             Lifetime feature = run.open("feature")) {
            GreeterService greeter = run.getInstance(GreeterService.class);
            assertThat(greeter.greet("di")).isEqualTo("hello-di");
            assertThat(run.findInstance(GreeterService.class)).containsSame(greeter);

            int firstId;
            try (Lifetime scenario1 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario1.enter()) {
                firstId = scenario1.getInstance(ScenarioState.class).id();
            }
            try (Lifetime scenario2 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario2.enter()) {
                assertThat(scenario2.getInstance(ScenarioState.class).id()).isNotEqualTo(firstId);
            }
        }
        assertThat(((MicronautApplicationConfiguration) config).context().isRunning()).isFalse();
    }

    @Test
    void customizesApplicationContextAndClosesIdempotently(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ApplicationContextBuilderCustomizer.class.getName()),
                PropertyCustomizer.class.getName() + "\n");

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, MicronautStarterTest.class.getClassLoader())) {
            ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                    .findFirst().orElseThrow();

            MicronautApplicationConfiguration config = (MicronautApplicationConfiguration) configProvider.create(
                    loader, Map.of());
            try (config) {
                assertThat(config.get("customizer.added", String.class)).contains("from-spi");
                assertThat(config.context().isRunning()).isTrue();
                assertThat(config.getList("missing.list", String.class)).isEmpty();
            }
            config.close(); // idempotent
            assertThat(config.context().isRunning()).isFalse();
        }
    }

    @Test
    void handlesNonMicronautConfigurationFallback() {
        ClassLoader loader = MicronautStarterTest.class.getClassLoader();
        Configuration plainConfig = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        try (Lifetime run = new MicronautObjectContainerProvider().create(plainConfig, loader).open("run")) {
            assertThat(run).isNotNull();
        }
    }
}
