package io.github.pickleflow.injection.micronaut;

import io.micronaut.context.ApplicationContext;
import io.github.pickleflow.injection.api.Lifetime;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MicronautObjectContainerTest {

    record Settings(String baseUrl) {}

    @Singleton
    static class SharedRegistry {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
    }

    @Singleton
    @Named("greeter")
    static class GreeterService {
        String greet(String name) {
            return "hello-" + name;
        }
    }

    @FeatureScoped
    static class BrowserSession implements AutoCloseable {
        private final SharedRegistry registry;
        boolean closed;

        BrowserSession(SharedRegistry registry) {
            this.registry = registry;
        }

        @Override
        public void close() {
            closed = true;
            registry.events.add("browser-closed");
        }
    }

    @ScenarioScoped
    static class ScenarioState implements AutoCloseable {
        private static final AtomicInteger SEQUENCE = new AtomicInteger();
        private final int id = SEQUENCE.incrementAndGet();
        private final SharedRegistry registry;
        boolean closed;

        ScenarioState(SharedRegistry registry) {
            this.registry = registry;
        }

        int id() {
            return id;
        }

        @Override
        public void close() {
            closed = true;
            registry.events.add("scenario-closed-" + id);
        }
    }

    static class PlainGlueSteps implements AutoCloseable {
        final GreeterService greeter;
        final ScenarioState state;
        final Settings settings;
        final SharedRegistry registry;

        PlainGlueSteps(GreeterService greeter, ScenarioState state, Settings settings, SharedRegistry registry) {
            this.greeter = greeter;
            this.state = state;
            this.settings = settings;
            this.registry = registry;
        }

        @Override
        public void close() {
            registry.events.add("glue-closed-" + state.id());
        }
    }

    /** Glue Micronaut has a bean definition of, without a scope, as its {@code @Inject} constructor gives it. */
    static class InjectedGlue {
        final SharedRegistry registry;

        @Inject
        InjectedGlue(SharedRegistry registry) {
            this.registry = registry;
        }

        @PreDestroy
        void dispose() {
            registry.events.add("injected-glue-destroyed");
        }
    }

    @Test
    void glueMicronautWouldMakeForEachLookupLivesInTheLifetimeResolvingItAndIsDestroyedWithIt() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");

        try (Lifetime run = container.open("run")) {
            SharedRegistry registry = run.getInstance(SharedRegistry.class);
            InjectedGlue first;
            try (Lifetime scenario = run.open("scenario")) {
                first = scenario.getInstance(InjectedGlue.class);
                assertThat(scenario.getInstance(InjectedGlue.class)).isSameAs(first);
                assertThat(first.registry).isSameAs(registry);
            }
            assertThat(registry.events).containsExactly("injected-glue-destroyed");
            try (Lifetime scenario = run.open("scenario")) {
                assertThat(scenario.getInstance(InjectedGlue.class)).isNotSameAs(first);
            }
            assertThat(registry.events).containsExactly("injected-glue-destroyed", "injected-glue-destroyed");
        }
    }

    @Test
    @SuppressWarnings("try")
    void isolatesCustomScopesAndInjectsMicronautBeansIntoPlainGlueClasses() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        container.addClass(PlainGlueSteps.class);
        container.addInstance(Settings.class, new Settings("https://example.test"));

        SharedRegistry registry;
        BrowserSession browser;
        int firstId;
        int secondId;
        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            registry = run.getInstance(SharedRegistry.class);
            browser = feature.getInstance(BrowserSession.class);
            assertThat(run.findInstance(GreeterService.class)).isPresent();
            assertThat(run.findInstance(ScenarioState.class)).isEmpty();
            assertThatThrownBy(() -> run.getInstance(ScenarioState.class))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> run.getInstance(String.class))
                    .isInstanceOf(NoSuchElementException.class);

            try (Lifetime scenario1 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario1.enter()) {
                PlainGlueSteps steps1 = scenario1.getInstance(PlainGlueSteps.class);
                assertThat(steps1.greeter.greet("micronaut")).isEqualTo("hello-micronaut");
                assertThat(steps1.settings.baseUrl()).isEqualTo("https://example.test");
                assertThat(scenario1.getInstance(BrowserSession.class)).isSameAs(browser);
                firstId = steps1.state.id();
                assertThat(scenario1.getInstance(ScenarioState.class)).isSameAs(steps1.state);
            }

            try (Lifetime scenario2 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario2.enter()) {
                PlainGlueSteps steps2 = scenario2.getInstance(PlainGlueSteps.class);
                secondId = steps2.state.id();
                assertThat(secondId).isNotEqualTo(firstId);
                assertThat(scenario2.getInstance(BrowserSession.class)).isSameAs(browser);
            }
        }

        assertThat(browser.closed).isTrue();
        assertThat(registry.events).containsExactly(
                "glue-closed-" + firstId,
                "scenario-closed-" + firstId,
                "glue-closed-" + secondId,
                "scenario-closed-" + secondId,
                "browser-closed"
        );
    }

    @Test
    void doesNotCloseExternalContextWhenRunCloses() {
        try (ApplicationContext external = ApplicationContext.builder().deduceEnvironment(false).start()) {
            MicronautObjectContainer container = new MicronautObjectContainer(external);
            try (Lifetime run = container.open("run")) {
                assertThat(run.getInstance(SharedRegistry.class)).isNotNull();
            }
            assertThat(external.isRunning()).isTrue();
        }
    }

    /** Glue classes with a circular constructor dependency. */
    static class CycleA {
        CycleA(CycleB b) {}
    }

    static class CycleB {
        CycleB(CycleA a) {}
    }

    @Test
    void detectsCircularDependenciesBetweenPlainDynamicGlueClasses() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        container.addClass(CycleA.class);
        container.addClass(CycleB.class);

        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            assertThatThrownBy(() -> scenario.getInstance(CycleA.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Circular dependency");
        }
    }

    @Test
    void validatesUnknownScopesAndClosedLifetimes() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone();
        assertThatThrownBy(() -> container.open("invalid")).isInstanceOf(IllegalArgumentException.class);
        try (Lifetime run = container.open("run")) {
            assertThat(run).isNotNull();
            assertThatThrownBy(() -> container.addClass(PlainGlueSteps.class))
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}
