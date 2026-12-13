package io.pickleflow.starter.standalone;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.smallrye.SmallRyeConfiguration;
import io.pickleflow.expression.spel.SpelExpressionEngine;
import io.pickleflow.injection.guice.GuiceObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import org.junit.jupiter.api.Test;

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
        ExpressionEngineProvider expressionProvider = ServiceLoader.load(ExpressionEngineProvider.class, loader)
                .findFirst().orElseThrow();

        assertThat(configProvider.priority()).isZero();
        assertThat(containerProvider.priority()).isZero();
        assertThat(expressionProvider.priority()).isZero();

        Configuration config = configProvider.create(loader, Map.of("starter.key", "ok"));
        assertThat(config).isInstanceOf(SmallRyeConfiguration.class);
        assertThat(config.get("starter.key", String.class)).contains("ok");
        assertThat(containerProvider.create(config, loader)).isInstanceOf(GuiceObjectContainer.class);
        assertThat(expressionProvider.create(config, loader)).isInstanceOf(SpelExpressionEngine.class);
    }
}
