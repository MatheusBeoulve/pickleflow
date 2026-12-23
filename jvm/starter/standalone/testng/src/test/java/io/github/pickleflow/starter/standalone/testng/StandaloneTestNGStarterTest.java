package io.github.pickleflow.starter.standalone.testng;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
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
import io.github.pickleflow.starter.standalone.StandaloneConfigurationProvider;
import io.github.pickleflow.starter.standalone.StandaloneObjectContainerProvider;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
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
class StandaloneTestNGStarterTest {

    public static final class StandaloneEndToEndSuite extends AbstractTestNGPickleFlowTests {
        static final List<String> EXECUTED = new CopyOnWriteArrayList<>();

        public StandaloneEndToEndSuite() {}

        @Override
        protected Map<String, String> configurationOverrides() {
            return Map.of("sample.env", "testng-guice", PickleFlowRuntime.QUERY_KEY, "@smoke");
        }

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            EXECUTED.clear();
            Leaf smoke = new Leaf(
                    new Descriptor("s.feature:4", Descriptor.Kind.SCENARIO, "Guice scenario", "scenario", null,
                            new Location(4, 3), List.of(new Tag("smoke", Map.of(), 3, 3))),
                    List.of(), List.of(), List.of(), lifetime -> {
                        Configuration cfg = lifetime.getInstance(Configuration.class);
                        EXECUTED.add("smoke:" + cfg.get("sample.env", String.class).orElse("missing"));
                    });
            Leaf slow = new Leaf(
                    new Descriptor("s.feature:8", Descriptor.Kind.SCENARIO, "Slow scenario", "scenario", null,
                            new Location(8, 3), List.of(new Tag("slow", Map.of(), 7, 3))),
                    List.of(), List.of(), List.of(), lifetime -> EXECUTED.add("slow"));
            Container feature = new Container(
                    new Descriptor("s.feature:1", Descriptor.Kind.FEATURE, "Standalone", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(smoke, slow));
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(overrides)
                    .features(List.of(feature))
                    .listener(listener)
                    .build();
        }
    }

    @Test
    void registersSharedConfigurationAndObjectContainerProvidersViaServiceLoader() {
        ClassLoader loader = StandaloneTestNGStarterTest.class.getClassLoader();
        assertThat(ServiceLoader.load(ConfigurationProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(StandaloneConfigurationProvider.class));
        assertThat(ServiceLoader.load(ObjectContainerProvider.class, loader))
                .anySatisfy(p -> assertThat(p).isInstanceOf(StandaloneObjectContainerProvider.class));

        Configuration configuration = new StandaloneConfigurationProvider()
                .create(loader, Map.of("sample.key", "ok"));
        assertThat(configuration.get("sample.key", String.class)).contains("ok");

        ObjectContainer container = new StandaloneObjectContainerProvider().create(configuration, loader);
        assertThat(container).isNotNull();
    }

    @Test
    void executesTestNGSuiteThroughStandaloneSmallRyeAndGuiceStack() {
        XmlSuite suite = new XmlSuite();
        suite.setName("StandaloneTestNG");
        XmlTest xmlTest = new XmlTest(suite);
        xmlTest.setName("Smoke");
        xmlTest.setXmlClasses(List.of(new XmlClass(StandaloneEndToEndSuite.class)));

        TestListenerAdapter adapter = new TestListenerAdapter();
        TestNG testNG = new TestNG(false);
        testNG.setXmlSuites(List.of(suite));
        testNG.addListener(adapter);
        testNG.run();

        assertThat(adapter.getPassedTests()).hasSize(1);
        assertThat(adapter.getFailedTests()).isEmpty();
        assertThat(adapter.getConfigurationFailures()).isEmpty();
        assertThat(StandaloneEndToEndSuite.EXECUTED).containsExactly("smoke:testng-guice");
    }
}
