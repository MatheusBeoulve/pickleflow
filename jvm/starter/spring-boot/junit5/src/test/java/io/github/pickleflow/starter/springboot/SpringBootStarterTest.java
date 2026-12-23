package io.github.pickleflow.starter.springboot;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.spring.ScenarioScoped;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.runner.core.ConfigurationProvider;
import io.github.pickleflow.runner.core.ObjectContainerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringBootStarterTest {

    @SpringBootApplication
    static class TestApplication {
    }

    /** Customizer verifying SpringApplicationCustomizer discovery. */
    public static final class PropertySpringApplicationCustomizer implements SpringApplicationCustomizer {
        @Override
        public void customize(SpringApplicationBuilder builder, ClassLoader loader, Map<String, String> overrides) {
            builder.properties(Map.of("customizer.added", "from-spi"));
        }
    }

    @Component("scenarioScopedProxy")
    @Scope(value = SpringObjectContainer.SCENARIO_SCOPE, proxyMode = ScopedProxyMode.TARGET_CLASS)
    static class ScenarioScopedProxy {
        private static final AtomicInteger SEQUENCE = new AtomicInteger();
        private final int id = SEQUENCE.incrementAndGet();

        public int ping() {
            return id;
        }
    }

    @Component
    @ScenarioScoped
    static class ScenarioState {
        private static final AtomicInteger SEQUENCE = new AtomicInteger();
        private final int id = SEQUENCE.incrementAndGet();

        int id() {
            return id;
        }
    }

    @Service("greeter")
    static class GreeterService {
        private final ScenarioScopedProxy scenarioProxy;

        GreeterService(ScenarioScopedProxy scenarioProxy) {
            this.scenarioProxy = scenarioProxy;
        }

        public String greet(String name) {
            return "hello-" + name;
        }

        boolean hasScenarioProxy() {
            return scenarioProxy != null;
        }
    }

    @Test
    @SuppressWarnings("try")
    void registersPriorityProvidersBootstrapsSpringBootAndEvaluatesBeans() {
        ClassLoader loader = SpringBootStarterTest.class.getClassLoader();

        ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                .findFirst().orElseThrow();
        ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                .findFirst().orElseThrow();

        assertThat(configProvider.priority()).isEqualTo(100);
        assertThat(containerProvider.priority()).isEqualTo(100);

        Configuration config = configProvider.create(loader, Map.of(
                SpringBootConfiguration.CLASSES_KEY, TestApplication.class.getName(),
                "app.env", "spring-test"
        ));
        assertThat(config).isInstanceOf(SpringBootConfiguration.class);
        assertThat(config.get("app.env", String.class)).contains("spring-test");
        assertThat(config.get("app.utf8", String.class)).contains("Olá PickleFlow");

        ObjectContainer objects = containerProvider.create(config, loader);
        assertThat(objects).isInstanceOf(SpringObjectContainer.class);

        try (Lifetime run = objects.open("run");
             Lifetime feature = run.open("feature")) {
            GreeterService greeter = run.getInstance(GreeterService.class);
            assertThat(greeter.greet("di")).isEqualTo("hello-di");
            assertThat(greeter.hasScenarioProxy()).isTrue();
            assertThat(run.findInstance("greeter")).containsSame(greeter);
            int firstId;
            try (Lifetime scenario1 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario1.enter()) {
                ScenarioState state1 = scenario1.getInstance(ScenarioState.class);
                firstId = state1.id();
                assertThat(scenario1.findInstance("springBootStarterTest.ScenarioState")).containsSame(state1);
                assertThat(scenario1.getInstance(ScenarioScopedProxy.class).ping()).isEqualTo(1);
            }
            try (Lifetime scenario2 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario2.enter()) {
                ScenarioState state2 = scenario2.getInstance(ScenarioState.class);
                assertThat(state2.id()).isNotEqualTo(firstId);
                assertThat(scenario2.findInstance("springBootStarterTest.ScenarioState")).containsSame(state2);
                assertThat(scenario2.getInstance(ScenarioScopedProxy.class).ping()).isEqualTo(2);
            }
        }
    }

    @Test
    void customizesSpringApplicationAndClosesConfiguration(@TempDir Path tempDir)
            throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(SpringApplicationCustomizer.class.getName()),
                PropertySpringApplicationCustomizer.class.getName() + "\n");

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, SpringBootStarterTest.class.getClassLoader())) {
            ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                    .findFirst().orElseThrow();

            Configuration config = configProvider.create(loader, Map.of(
                    SpringBootConfiguration.CLASSES_KEY, TestApplication.class.getName()));
            try (SpringBootConfiguration bootConfig = (SpringBootConfiguration) config) {
                assertThat(bootConfig.get("customizer.added", String.class)).contains("from-spi");
                assertThat(bootConfig.context().isActive()).isTrue();
                assertThat(bootConfig.findBean("missingBean")).isEmpty();
                assertThat(bootConfig.getList("missing.list", String.class)).isEmpty();
            }
            ((SpringBootConfiguration) config).close(); // idempotent
            assertThat(((SpringBootConfiguration) config).context().isActive()).isFalse();
        }
    }

    @Test
    void coversSpringBootConfigurationDefaultsProfilesInvalidClassAndNonBootFallbacks() {
        ClassLoader loader = SpringBootStarterTest.class.getClassLoader();

        // Invalid class name fails with IllegalArgumentException
        assertThatThrownBy(() -> SpringBootConfiguration.bootstrap(
                loader, Map.of(SpringBootConfiguration.CLASSES_KEY, "com.example.NoSuchSpringClass")))
                .isInstanceOf(IllegalArgumentException.class);

        // Blank classes boots EmptySpringConfiguration; profiles & NONE web-type accepted
        try (SpringBootConfiguration emptyConfig = SpringBootConfiguration.bootstrap(loader, Map.of(
                SpringBootConfiguration.CLASSES_KEY, " , ",
                SpringBootConfiguration.PROFILES_KEY, "dev, ,test",
                SpringBootConfiguration.WEB_TYPE_KEY, "none"))) {
            assertThat(emptyConfig.context().getEnvironment().getActiveProfiles()).containsExactly("dev", "test");
            assertThat(emptyConfig.findBean("nonexistent")).isEmpty();
        }

        // Providers gracefully handle a non-SpringBootConfiguration Configuration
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
        try (Lifetime run = new SpringBootObjectContainerProvider().create(plainConfig, loader).open("run")) {
            assertThat(run).isNotNull();
        }
    }

    @Test
    void bootstrapsExplicitProgrammaticSourcesWithoutClassesProperty() {
        ClassLoader loader = SpringBootStarterTest.class.getClassLoader();
        try (SpringBootConfiguration config = SpringBootConfiguration.bootstrap(
                loader, Map.of("app.env", "programmatic"), TestApplication.class)) {
            assertThat(config.get("app.env", String.class)).contains("programmatic");
            assertThat(config.findBean("greeter")).isPresent();
        }
    }
}
