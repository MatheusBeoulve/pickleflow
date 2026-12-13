package io.pickleflow.starter.springboot;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.spring.SpringObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class SpringBootStarterTest {

    @SpringBootApplication
    static class TestApplication {}

    @Service("greeter")
    static class GreeterService {
        public String greet(String name) {
            return "hello-" + name;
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

        try (Lifetime run = objects.open("run")) {
            assertThat(run.getInstance(GreeterService.class).greet("di")).isEqualTo("hello-di");
        }
    }
}
