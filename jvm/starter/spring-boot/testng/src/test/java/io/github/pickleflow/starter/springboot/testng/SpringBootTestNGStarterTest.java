package io.github.pickleflow.starter.springboot.testng;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.runner.core.ConfigurationProvider;
import io.github.pickleflow.runner.core.ObjectContainerProvider;
import io.github.pickleflow.runner.core.PickleFlowRuntime;
import io.github.pickleflow.runner.testng.AbstractTestNGPickleFlowTests;
import io.github.pickleflow.runtime.Launcher;
import io.github.pickleflow.starter.springboot.SpringBootConfiguration;
import io.github.pickleflow.starter.springboot.SpringBootConfigurationProvider;
import io.github.pickleflow.starter.springboot.SpringBootObjectContainerProvider;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.testng.TestListenerAdapter;
import org.testng.TestNG;
import org.testng.xml.XmlClass;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

@NullMarked
class SpringBootTestNGStarterTest {

    public record Greeter(String prefix) {}

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    public static class TestSpringApp {
        public TestSpringApp() {}

        @Bean
        Greeter greeter() {
            return new Greeter("hello-from-spring");
        }
    }

    public static final class SpringBootEndToEndSuite extends AbstractTestNGPickleFlowTests {
        static final List<String> OBSERVED = new CopyOnWriteArrayList<>();

        public SpringBootEndToEndSuite() {}

        @Override
        protected Map<String, String> configurationOverrides() {
            return Map.of(
                    SpringBootConfiguration.CLASSES_KEY, TestSpringApp.class.getName(),
                    "sample.spring.env", "testng-boot");
        }

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            OBSERVED.clear();
            Leaf scenario = new Leaf(
                    new Descriptor("b.feature:3", Descriptor.Kind.SCENARIO, "Spring scenario", "scenario", null,
                            new Location(3, 3), List.of()),
                    List.of(), List.of(), List.of(), lifetime -> {
                        Greeter greeter = lifetime.getInstance(Greeter.class);
                        Configuration cfg = lifetime.getInstance(Configuration.class);
                        OBSERVED.add(greeter.prefix() + ":" + cfg.get("sample.spring.env", String.class).orElse(""));
                    });
            Container feature = new Container(
                    new Descriptor("b.feature:1", Descriptor.Kind.FEATURE, "Boot", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(overrides)
                    .features(List.of(feature))
                    .listener(listener)
                    .build();
        }
    }

    @Test
    void registersSharedSpringBootProvidersViaServiceLoader() throws Exception {
        ClassLoader loader = SpringBootTestNGStarterTest.class.getClassLoader();
        assertThat(ServiceLoader.load(ConfigurationProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(SpringBootConfigurationProvider.class));
        assertThat(ServiceLoader.load(ObjectContainerProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(SpringBootObjectContainerProvider.class));

        Configuration configuration = new SpringBootConfigurationProvider()
                .create(loader, Map.of("sample.spring.key", "hello"));
        try {
            assertThat(configuration.get("sample.spring.key", String.class)).contains("hello");
            ObjectContainer container = new SpringBootObjectContainerProvider().create(configuration, loader);
            assertThat(container).isNotNull();
        } finally {
            if (configuration instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }
    }

    @Test
    void executesTestNGSuiteWithInjectedSpringBeansAndEnvironment() {
        XmlSuite suite = new XmlSuite();
        suite.setName("SpringBootTestNG");
        XmlTest xmlTest = new XmlTest(suite);
        xmlTest.setName("Boot");
        xmlTest.setXmlClasses(List.of(new XmlClass(SpringBootEndToEndSuite.class)));

        TestListenerAdapter adapter = new TestListenerAdapter();
        TestNG testNG = new TestNG(false);
        testNG.setXmlSuites(List.of(suite));
        testNG.addListener(adapter);
        testNG.run();

        assertThat(adapter.getPassedTests()).hasSize(1);
        assertThat(adapter.getFailedTests()).isEmpty();
        assertThat(adapter.getConfigurationFailures()).isEmpty();
        assertThat(SpringBootEndToEndSuite.OBSERVED).containsExactly("hello-from-spring:testng-boot");
    }
}
