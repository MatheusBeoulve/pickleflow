package io.pickleflow.starter.standalone;

import com.google.inject.AbstractModule;
import com.google.inject.Key;
import com.google.inject.Module;
import com.google.inject.name.Names;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.smallrye.SmallRyeConfiguration;
import io.pickleflow.expression.spel.SpelExpressionEngine;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.guice.GuiceObjectContainer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.runner.core.PickleFlowRuntime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

        assertThat(expressionProvider.name()).isEqualTo("spel");
        assertThat(configProvider.priority()).isZero();
        assertThat(containerProvider.priority()).isZero();
        assertThat(expressionProvider.priority()).isZero();

        Configuration config = configProvider.create(loader, Map.of("starter.key", "ok"));
        assertThat(config).isInstanceOf(SmallRyeConfiguration.class);
        assertThat(config.get("starter.key", String.class)).contains("ok");
        assertThat(containerProvider.create(config, loader)).isInstanceOf(GuiceObjectContainer.class);
        assertThat(expressionProvider.create(config, loader)).isInstanceOf(SpelExpressionEngine.class);
    }

    @Test
    void discoversOrderedGuiceModuleProvidersWithConfigurationAndCacheSize(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(GuiceModuleProvider.class.getName()),
                SecondModuleProvider.class.getName() + "\n"
                        + FirstModuleProvider.class.getName() + "\n"
                        + DefaultOrderModuleProvider.class.getName() + "\n");
        Files.writeString(services.resolve(Module.class.getName()),
                DirectServiceModule.class.getName() + "\n");
        ORDER_LOG.clear();

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, StandaloneStarterTest.class.getClassLoader())) {
            ConfigurationProvider configProvider = ServiceLoader.load(ConfigurationProvider.class, loader)
                    .findFirst().orElseThrow();
            ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                    .findFirst().orElseThrow();
            ExpressionEngineProvider expressionProvider = ServiceLoader.load(ExpressionEngineProvider.class, loader)
                    .findFirst().orElseThrow();

            Configuration config = configProvider.create(loader, Map.of(
                    "guice.mode", "configured",
                    PickleFlowRuntime.EXPRESSION_CACHE_SIZE_KEY, "4"));
            ObjectContainer container = containerProvider.create(config, loader);
            assertThat(expressionProvider.create(config, loader)).isInstanceOf(SpelExpressionEngine.class);

            try (Lifetime run = container.open("run")) {
                assertThat(run.findInstance("mode")).contains("configured");
                assertThat(run.findInstance("direct")).contains("from-module");
                assertThat(run.findInstance("plain")).isEmpty();
            }
        }
        assertThat(ORDER_LOG).containsExactly("first", "default", "second");
    }

    /** GuiceModuleProvider using default order() and returning null. */
    public static final class DefaultOrderModuleProvider implements GuiceModuleProvider {
        @Override
        public Module create(Configuration configuration, ClassLoader loader) {
            ORDER_LOG.add("default");
            return null;
        }
    }

    /** Direct Guice Module discovered via ServiceLoader. */
    public static final class DirectServiceModule extends AbstractModule {
        @Override
        protected void configure() {
            bind(Key.get(String.class, Names.named("direct"))).toInstance("from-module");
        }
    }

    private static final List<String> ORDER_LOG = new ArrayList<>();

    /** First ordered test GuiceModuleProvider. */
    public static final class FirstModuleProvider implements GuiceModuleProvider {
        @Override
        public int order() {
            return -5;
        }

        @Override
        public Module create(Configuration configuration, ClassLoader loader) {
            ORDER_LOG.add("first");
            String mode = configuration.get("guice.mode", String.class).orElse("default");
            return new AbstractModule() {
                @Override
                protected void configure() {
                    bind(Key.get(String.class, Names.named("mode"))).toInstance(mode);
                }
            };
        }
    }

    /** Second ordered test GuiceModuleProvider opting out. */
    public static final class SecondModuleProvider implements GuiceModuleProvider {
        @Override
        public int order() {
            return 5;
        }

        @Override
        public Module create(Configuration configuration, ClassLoader loader) {
            ORDER_LOG.add("second");
            return null;
        }
    }
}
