package io.github.pickleflow.starter.springboot.testng;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.runtime.Launcher;
import io.github.pickleflow.platform.tree.Configuring;
import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.runner.RunnerConfigurations;
import io.github.pickleflow.runner.testng.AbstractTestNGPickleFlowTests;
import io.github.pickleflow.starter.springboot.SpringBootObjectContainerProvider;
import io.github.pickleflow.starter.springboot.test.SpringTestConfigurer;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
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

    /** What the scenario runs as a test of. */
    @SpringBootTest(classes = TestSpringApp.class)
    public static class GreeterScenarios {
        public GreeterScenarios() {}
    }

    public static final class SpringBootEndToEndSuite extends AbstractTestNGPickleFlowTests {
        static final List<String> OBSERVED = new CopyOnWriteArrayList<>();

        public SpringBootEndToEndSuite() {}

        @Override
        protected Map<String, String> configurationOverrides() {
            return Map.of("sample.spring.env", "testng-boot");
        }

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            OBSERVED.clear();
            Leaf step = new Leaf(
                    new Descriptor("b.feature:4", Descriptor.Kind.STEP, "Spring step", null, null,
                            new Location(4, 5), List.of()),
                    List.of(), List.of(), List.of(), lifetime -> {
                        Greeter greeter = lifetime.getInstance(Greeter.class);
                        Configuration cfg = lifetime.getInstance(Configuration.class);
                        OBSERVED.add(greeter.prefix() + ":" + cfg.get("sample.spring.env", String.class).orElse(""));
                    });
            Container scenario = new Container(
                    new Descriptor("b.feature:3", Descriptor.Kind.SCENARIO, "Spring scenario", "scenario", null,
                            new Location(3, 3), List.of()),
                    1, OnChildFailure.STOP, List.of(),
                    List.of(new Around("configurer", Around.Kind.CONFIGURER,
                            Configuring.middleware(SpringTestConfigurer.of(GreeterScenarios.class)))),
                    List.of(), List.of(step));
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
    void registersTheSpringBootObjectContainerProviderViaServiceLoader() {
        ClassLoader loader = SpringBootTestNGStarterTest.class.getClassLoader();
        assertThat(ServiceLoader.load(ObjectContainerProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(SpringBootObjectContainerProvider.class));
        ObjectContainer container = new SpringBootObjectContainerProvider()
                .create(RunnerConfigurations.defaults(loader, Map.of()), loader);
        assertThat(container).isInstanceOf(SpringObjectContainer.class);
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
