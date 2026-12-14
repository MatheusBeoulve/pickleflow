package io.pickleflow.starter.springboot;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.expression.spel.SpelCustomizer;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.spring.ScenarioScoped;
import io.pickleflow.injection.spring.SpringObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.runner.core.PickleFlowRuntime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.core.convert.ConversionService;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringBootStarterTest {

    record Money(int cents) {}

    @SpringBootApplication
    static class TestApplication {
        @Bean
        ConversionService conversionService() {
            ApplicationConversionService service = new ApplicationConversionService();
            service.addConverter(String.class, Money.class, source -> new Money(Integer.parseInt(source)));
            service.addConverter(Money.class, String.class, money -> "$" + money.cents());
            return service;
        }

        @Bean
        SpelCustomizer appSpelCustomizer() {
            return (evaluationContext, expressionContext) -> evaluationContext.setVariable("appCustom", "from-bean");
        }

        @Bean
        SpelCustomizer duplicateSpelCustomizer() {
            return new DuplicateSpelCustomizer();
        }
    }

    /** Customizer registered both as a Spring bean and via ServiceLoader to verify deduplication. */
    public static final class DuplicateSpelCustomizer implements SpelCustomizer {
        static final AtomicInteger CALLS = new AtomicInteger();

        @Override
        public void customize(StandardEvaluationContext evaluationContext, ExpressionContext expressionContext) {
            CALLS.incrementAndGet();
            evaluationContext.setVariable("deduped", "once");
        }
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
        ExpressionEngineProvider expressionProvider = ServiceLoader.load(ExpressionEngineProvider.class, loader)
                .findFirst().orElseThrow();

        assertThat(expressionProvider.name()).isEqualTo("spel");
        assertThat(configProvider.priority()).isEqualTo(100);
        assertThat(containerProvider.priority()).isEqualTo(100);
        assertThat(expressionProvider.priority()).isEqualTo(100);

        Configuration config = configProvider.create(loader, Map.of(
                SpringBootConfiguration.CLASSES_KEY, TestApplication.class.getName(),
                "app.env", "spring-test"
        ));
        assertThat(config).isInstanceOf(SpringBootConfiguration.class);
        assertThat(config.get("app.env", String.class)).contains("spring-test");
        assertThat(config.get("app.utf8", String.class)).contains("Olá PickleFlow");

        ObjectContainer objects = containerProvider.create(config, loader);
        assertThat(objects).isInstanceOf(SpringObjectContainer.class);

        ExpressionEngine engine = expressionProvider.create(config, loader);
        Optional<String> greeting = engine.evaluate("@greeter.greet('pickleflow')", new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        }, String.class);
        assertThat(greeting).contains("hello-pickleflow");

        Optional<Money> converted = engine.evaluate("'425'", emptyContext(), Money.class);
        assertThat(converted).contains(new Money(425));
        assertThat(engine.evaluate("#money", new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return "money".equals(name) ? Optional.of(new Money(425)) : Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        }, String.class)).contains("$425");
        assertThat(engine.evaluate("#appCustom", emptyContext(), String.class)).contains("from-bean");
        Optional<Duration> duration = engine.evaluate("'PT15S'", emptyContext(), Duration.class);
        assertThat(duration).contains(Duration.ofSeconds(15));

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
                assertThat(engine.evaluate("@scenarioScopedProxy.ping()", emptyContext(), Integer.class))
                        .contains(1);
            }
            try (Lifetime scenario2 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario2.enter()) {
                ScenarioState state2 = scenario2.getInstance(ScenarioState.class);
                assertThat(state2.id()).isNotEqualTo(firstId);
                assertThat(scenario2.findInstance("springBootStarterTest.ScenarioState")).containsSame(state2);
                assertThat(engine.evaluate("@scenarioScopedProxy.ping()", emptyContext(), Integer.class))
                        .contains(2);
            }
        }
    }

    @Test
    void customizesSpringApplicationDeduplicatesSpelCustomizersAndClosesConfiguration(@TempDir Path tempDir)
            throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(SpringApplicationCustomizer.class.getName()),
                PropertySpringApplicationCustomizer.class.getName() + "\n");
        Files.writeString(services.resolve(SpelCustomizer.class.getName()),
                DuplicateSpelCustomizer.class.getName() + "\n");

        DuplicateSpelCustomizer.CALLS.set(0);
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, SpringBootStarterTest.class.getClassLoader())) {
            ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                    .findFirst().orElseThrow();
            ExpressionEngineProvider expressionProvider = ServiceLoader.load(ExpressionEngineProvider.class, loader)
                    .findFirst().orElseThrow();

            Configuration config = configProvider.create(loader, Map.of(
                    SpringBootConfiguration.CLASSES_KEY, TestApplication.class.getName(),
                    PickleFlowRuntime.EXPRESSION_CACHE_SIZE_KEY, "8"
            ));
            try (SpringBootConfiguration bootConfig = (SpringBootConfiguration) config) {
                assertThat(bootConfig.get("customizer.added", String.class)).contains("from-spi");
                ExpressionEngine engine = expressionProvider.create(bootConfig, loader);
                engine.validate("1 + 2");
                assertThatThrownBy(() -> engine.validate("1 + ("))
                        .isInstanceOf(ExpressionException.class);
                assertThat(engine.evaluate("#deduped", emptyContext(), String.class)).contains("once");
                assertThat(DuplicateSpelCustomizer.CALLS.get()).isEqualTo(1);
                assertThat(bootConfig.context().isActive()).isTrue();
                assertThat(bootConfig.findBean("missingBean")).isEmpty();
                assertThat(bootConfig.getList("missing.list", String.class)).isEmpty();

                // Restricted mode skips Spring bean fallback on SpringBeanExpressionEngine
                ExpressionContext restricted = new ExpressionContext() {
                    @Override
                    public Optional<Object> variable(String name) {
                        return Optional.empty();
                    }

                    @Override
                    public Optional<Object> bean(String name) {
                        return Optional.empty();
                    }

                    @Override
                    public boolean restricted() {
                        return true;
                    }
                };
                assertThatThrownBy(() -> engine.evaluate("@greeter", restricted, Object.class))
                        .isInstanceOf(ExpressionException.class);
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
        ExpressionEngine plainEngine = new SpringBootExpressionEngineProvider().create(plainConfig, loader);
        assertThat(plainEngine.evaluate("1 + 2", emptyContext(), Integer.class)).contains(3);
    }

    private static ExpressionContext emptyContext() {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
    }
}
