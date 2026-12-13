package io.pickleflow.starter.springboot;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.spring.ScenarioScoped;
import io.pickleflow.injection.spring.SpringObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.core.convert.ConversionService;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SpringBootStarterTest {

    record Money(int cents) {}

    @SpringBootApplication
    static class TestApplication {
        @Bean
        ConversionService conversionService() {
            ApplicationConversionService service = new ApplicationConversionService();
            service.addConverter(String.class, Money.class, source -> new Money(Integer.parseInt(source)));
            return service;
        }
    }

    @Component
    @Scope(value = SpringObjectContainer.SCENARIO_SCOPE, proxyMode = ScopedProxyMode.TARGET_CLASS)
    static class ScenarioScopedProxy {
        int ping() {
            return 1;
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
    void registersPriorityProvidersBootstrapsSpringBootAndEvaluatesBeans() {
        ClassLoader loader = SpringBootStarterTest.class.getClassLoader();

        ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                .findFirst().orElseThrow();
        ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                .findFirst().orElseThrow();
        ExpressionEngineProvider expressionProvider = ServiceLoader.load(ExpressionEngineProvider.class, loader)
                .findFirst().orElseThrow();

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
        Optional<Duration> duration = engine.evaluate("'PT15S'", emptyContext(), Duration.class);
        assertThat(duration).contains(Duration.ofSeconds(15));

        try (Lifetime run = objects.open("run");
             Lifetime feature = run.open("feature")) {
            GreeterService greeter = run.getInstance(GreeterService.class);
            assertThat(greeter.greet("di")).isEqualTo("hello-di");
            assertThat(greeter.hasScenarioProxy()).isTrue();
            assertThat(run.findInstance("greeter")).containsSame(greeter);
            int firstId;
            try (Lifetime scenario1 = feature.open("scenario")) {
                ScenarioState state1 = scenario1.getInstance(ScenarioState.class);
                firstId = state1.id();
                assertThat(scenario1.findInstance("springBootStarterTest.ScenarioState")).containsSame(state1);
            }
            try (Lifetime scenario2 = feature.open("scenario")) {
                ScenarioState state2 = scenario2.getInstance(ScenarioState.class);
                assertThat(state2.id()).isNotEqualTo(firstId);
                assertThat(scenario2.findInstance("springBootStarterTest.ScenarioState")).containsSame(state2);
            }
        }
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
