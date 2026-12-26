package io.github.pickleflow.starter.micronaut;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.injection.micronaut.ScenarioScoped;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.tree.Configuring;
import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.runner.RunnerConfigurations;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class MicronautStarterTest {

    @AfterEach
    void clearContexts() {
        MicronautContextConfigurer.clearCache();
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
    void theRunsGlueComesFromAPlainMicronautContextAndNoConfigurationProviderIsAdded() {
        ClassLoader loader = MicronautStarterTest.class.getClassLoader();

        ObjectContainerProvider containerProvider = ServiceLoader.load(ObjectContainerProvider.class, loader)
                .findFirst().orElseThrow();
        assertThat(containerProvider).isInstanceOf(MicronautObjectContainerProvider.class);
        assertThat(containerProvider.priority()).isEqualTo(MicronautObjectContainerProvider.PRIORITY);
        ObjectContainer objects = containerProvider.create(RunnerConfigurations.defaults(loader, Map.of()), loader);
        assertThat(objects).isInstanceOf(MicronautObjectContainer.class);

        assertThat(ServiceLoader.load(ConfigurationProvider.class, loader)).isEmpty();
    }

    @Test
    void scenariosRunInTheContextTheirConfigurerStartsWithScenarioScopesAndLayeredConfiguration() {
        ClassLoader loader = MicronautStarterTest.class.getClassLoader();
        List<String> observed = new CopyOnWriteArrayList<>();
        List<Integer> states = new CopyOnWriteArrayList<>();
        List<String> failures = new CopyOnWriteArrayList<>();
        MicronautContextConfigurer configurer = MicronautContextConfigurer.builder()
                .property("app.env", "micronaut-test")
                .build();
        List<Node> scenarios = new ArrayList<>();
        for (String name : List.of("first", "second")) {
            Leaf step = new Leaf(
                    new Descriptor(name + ":2", Descriptor.Kind.STEP, "step", null, null, new Location(2, 5),
                            List.of()),
                    List.of(), List.of(), List.of(), lifetime -> {
                        Configuration configuration = lifetime.getInstance(Configuration.class);
                        states.add(lifetime.getInstance(ScenarioState.class).id());
                        observed.add(lifetime.getInstance(GreeterService.class).greet(name)
                                + ":" + configuration.get("app.env", String.class).orElse("")
                                + ":" + configuration.get("app.utf8", String.class).orElse(""));
                    });
            scenarios.add(new Container(
                    new Descriptor(name, Descriptor.Kind.SCENARIO, name, "scenario", null, new Location(1, 3),
                            List.of()),
                    1, OnChildFailure.STOP, List.of(),
                    List.of(new Around("configurer", Around.Kind.CONFIGURER, Configuring.middleware(configurer))),
                    List.of(), List.of(step)));
        }
        Container feature = new Container(
                new Descriptor("micronaut", Descriptor.Kind.FEATURE, "Micronaut", "feature", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), scenarios);

        Result result = PickleFlowRuntime.builder(loader)
                .discover(false)
                .overrides(Map.of())
                .features(List.of(feature))
                .listener(event -> {
                    if (event instanceof Completed completed && completed.result().failure() != null) {
                        failures.add(completed.node().descriptor().name() + ": " + completed.result().failure());
                    }
                })
                .build()
                .run();

        assertThat(result.status()).as("failures=%s", failures).isEqualTo(Status.PASSED);
        assertThat(observed).containsExactly(
                "hello-first:micronaut-test:Olá PickleFlow", "hello-second:micronaut-test:Olá PickleFlow");
        assertThat(states).as("a scenario state of each scenario").hasSize(2).doesNotHaveDuplicates();
    }
}
