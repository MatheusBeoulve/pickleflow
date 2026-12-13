package io.pickleflow.injection.spring;

import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringObjectContainerTest {

    interface Clock {
        long millis();
    }

    record Settings(String baseUrl) {}

    @Service
    static class SharedRegistry {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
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
    static class ScenarioTracker implements DisposableBean {
        private final SharedRegistry registry;
        boolean destroyed;

        ScenarioTracker(SharedRegistry registry) {
            this.registry = registry;
        }

        @Override
        public void destroy() {
            destroyed = true;
            registry.events.add("tracker-predestroy");
        }
    }

    static class CheckoutSteps implements AutoCloseable {
        final BrowserSession browser;
        final ScenarioTracker tracker;
        final Settings settings;
        final SharedRegistry registry;
        boolean closed;

        CheckoutSteps(BrowserSession browser, ScenarioTracker tracker, Settings settings, SharedRegistry registry) {
            this.browser = browser;
            this.tracker = tracker;
            this.settings = settings;
            this.registry = registry;
        }

        @Override
        public void close() {
            closed = true;
            registry.events.add("steps-closed");
        }
    }

    @Configuration
    static class TestConfig {
        @Bean
        SharedRegistry sharedRegistry() {
            return new SharedRegistry();
        }
    }

    @Test
    void injectsSpringSingletonsScopedBeansAndDisposesLifetimesInOrder() {
        SpringObjectContainer container = SpringObjectContainer.standalone(TestConfig.class);
        container.addClass(BrowserSession.class);
        container.addClass(ScenarioTracker.class);
        container.addClass(CheckoutSteps.class);
        container.addInstance(Settings.class, new Settings("https://spring.test"));

        SharedRegistry registry;
        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            registry = run.getInstance(SharedRegistry.class);
            CheckoutSteps first;
            try (Lifetime scenario = feature.open("scenario")) {
                first = scenario.getInstance(CheckoutSteps.class);
                assertThat(first.settings.baseUrl()).isEqualTo("https://spring.test");
                assertThat(first.browser).isSameAs(feature.getInstance(BrowserSession.class));
                assertThat(scenario.getInstance(CheckoutSteps.class)).isSameAs(first);
            }
            assertThat(first.closed).isTrue();
            assertThat(first.tracker.destroyed).isTrue();
            assertThat(first.browser.closed).isFalse();

            try (Lifetime scenario2 = feature.open("scenario")) {
                CheckoutSteps second = scenario2.getInstance(CheckoutSteps.class);
                assertThat(second).isNotSameAs(first);
                assertThat(second.tracker).isNotSameAs(first.tracker);
                assertThat(second.browser).isSameAs(first.browser);
                assertThat(second.registry).isSameAs(registry);
            }
        }
        assertThat(registry.events).contains("steps-closed", "tracker-predestroy", "browser-closed");
    }

    @Test
    void supportsAddedInstanceShadowingAssignableLookupAndConcurrentVirtualThreads() throws Exception {
        SpringObjectContainer container = SpringObjectContainer.standalone(TestConfig.class);
        container.addClass(BrowserSession.class);
        container.addClass(ScenarioTracker.class);
        container.addClass(CheckoutSteps.class);
        container.addInstance(Settings.class, new Settings("https://spring.test"));

        Clock outerClock = () -> 1L;
        Clock innerClock = () -> 2L;

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThat(run.getInstance(Record.class)).isInstanceOf(Settings.class);
            run.addInstance(Clock.class, outerClock);
            assertThat(feature.getInstance(Clock.class)).isSameAs(outerClock);
            feature.addInstance(Clock.class, innerClock);

            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                CountDownLatch ready = new CountDownLatch(2);
                Future<CheckoutSteps> f1 = executor.submit(() -> {
                    try (Lifetime s1 = feature.open("scenario")) {
                        ready.countDown();
                        ready.await();
                        assertThat(s1.getInstance(Clock.class)).isSameAs(innerClock);
                        return s1.getInstance(CheckoutSteps.class);
                    }
                });
                Future<CheckoutSteps> f2 = executor.submit(() -> {
                    try (Lifetime s2 = feature.open("scenario")) {
                        ready.countDown();
                        ready.await();
                        return s2.getInstance(CheckoutSteps.class);
                    }
                });
                CheckoutSteps c1 = f1.get();
                CheckoutSteps c2 = f2.get();
                assertThat(c1).isNotSameAs(c2);
                assertThat(c1.browser).isSameAs(c2.browser);
                assertThat(c1.closed).isTrue();
                assertThat(c2.closed).isTrue();
            }
        }
    }

    @Test
    void rejectsUnknownScopesAndLateMutations() {
        ObjectContainer container = SpringObjectContainer.standalone();
        assertThatThrownBy(() -> container.open("unknown")).isInstanceOf(IllegalArgumentException.class);
        try (Lifetime run = container.open("run")) {
            assertThatThrownBy(() -> container.addClass(SharedRegistry.class)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> container.addInstance(Settings.class, new Settings("x")))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> run.open("unknown")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> run.getInstance(Clock.class)).isInstanceOf(NoSuchElementException.class);
        }
    }
}
