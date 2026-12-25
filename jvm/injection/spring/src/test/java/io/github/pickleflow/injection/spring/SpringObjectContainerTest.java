package io.github.pickleflow.injection.spring;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.support.ScopeNotActiveException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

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

    static class ClockSteps {
        final Clock clock;

        ClockSteps(Clock clock) {
            this.clock = clock;
        }
    }

    static class BaseGlue {}

    static class SubGlue extends BaseGlue {}

    @Configuration
    static class SubGlueConfig {
        @Bean
        SubGlue subGlue() {
            return new SubGlue();
        }
    }

    @Configuration
    static class ScopedProxyConfig {
        @Bean
        @Scope(value = SpringObjectContainer.SCENARIO_SCOPE, proxyMode = ScopedProxyMode.TARGET_CLASS)
        ScenarioCounter scenarioCounter() {
            return new ScenarioCounter();
        }

        @Bean
        CounterFacade counterFacade(ScenarioCounter scenarioCounter) {
            return new CounterFacade(scenarioCounter);
        }
    }

    static class ScenarioCounter {
        private int count;

        int increment() {
            return ++count;
        }
    }

    static class CounterFacade {
        private final ScenarioCounter counter;

        CounterFacade(ScenarioCounter counter) {
            this.counter = counter;
        }

        int increment() {
            return counter.increment();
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
    void closesHandedOverResourcesInReverseOrderAfterTheLifetimesOwnBeans() {
        SpringObjectContainer container = SpringObjectContainer.standalone(TestConfig.class);
        container.addClass(BrowserSession.class);
        container.addClass(ScenarioTracker.class);
        container.addClass(CheckoutSteps.class);
        container.addInstance(Settings.class, new Settings("https://spring.test"));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            SharedRegistry registry = run.getInstance(SharedRegistry.class);
            Lifetime scenario = feature.open("scenario");
            scenario.onClose(() -> registry.events.add("first"));
            scenario.getInstance(CheckoutSteps.class);
            scenario.onClose(() -> registry.events.add("second"));
            registry.events.clear();

            scenario.close();
            scenario.close();

            assertThat(registry.events).containsSubsequence("steps-closed", "second", "first");
            assertThat(registry.events).filteredOn(event -> event.equals("first")).hasSize(1);
            assertThatThrownBy(() -> scenario.onClose(() -> { })).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void findsSingletonsAndCreatedScopedBeansWithoutCreatingAny() {
        SpringObjectContainer container = SpringObjectContainer.standalone(TestConfig.class);
        container.addClass(BrowserSession.class);
        container.addClass(ScenarioTracker.class);
        container.addClass(CheckoutSteps.class);
        container.addInstance(Settings.class, new Settings("https://spring.test"));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThat(feature.findInstance(SharedRegistry.class)).isPresent();
            assertThat(feature.findInstance(BrowserSession.class)).as("a feature bean not created yet").isEmpty();

            BrowserSession browser = feature.getInstance(BrowserSession.class);

            assertThat(feature.findInstance(BrowserSession.class)).containsSame(browser);
            assertThat(feature.findInstance(Clock.class)).isEmpty();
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

    @Test
    void constructorInjectsPerLifetimeAddedInstanceAndShadowsOuter() {
        SpringObjectContainer container = SpringObjectContainer.standalone();
        container.addClass(ClockSteps.class);
        Clock runClock = () -> 11L;
        Clock featureClock = () -> 22L;

        try (Lifetime run = container.open("run")) {
            run.addInstance(Clock.class, runClock);
            try (Lifetime feature1 = run.open("feature");
                 Lifetime scenario1 = feature1.open("scenario")) {
                assertThat(scenario1.getInstance(ClockSteps.class).clock.millis()).isEqualTo(11L);
            }
            try (Lifetime feature2 = run.open("feature")) {
                feature2.addInstance(Clock.class, featureClock);
                try (Lifetime scenario2 = feature2.open("scenario")) {
                    assertThat(scenario2.getInstance(ClockSteps.class).clock.millis()).isEqualTo(22L);
                }
            }
        }
    }

    @Test
    void runsSharingAContextEachInjectTheirOwnObjects() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.refresh();
            SpringObjectContainer first = new SpringObjectContainer(context);
            SpringObjectContainer second = new SpringObjectContainer(context);
            first.addClass(ClockSteps.class);
            second.addClass(ClockSteps.class);
            first.addInstance(Clock.class, () -> 1L);
            second.addInstance(Clock.class, () -> 2L);

            try (Lifetime firstRun = first.open("run");
                 Lifetime secondRun = second.open("run");
                 Lifetime firstScenario = firstRun.open("scenario");
                 Lifetime secondScenario = secondRun.open("scenario")) {
                // each run's glue gets its own run's object, not the one of the container registered last
                assertThat(firstScenario.getInstance(ClockSteps.class).clock.millis()).isEqualTo(1L);
                assertThat(secondScenario.getInstance(ClockSteps.class).clock.millis()).isEqualTo(2L);
            }
        }
    }

    record ClockReader(Clock clock) {}

    @Configuration
    static class ClockReaderConfig {
        @Bean
        @Scope("prototype")
        ClockReader clockReader(Clock clock) {
            return new ClockReader(clock);
        }
    }

    @Test
    void outsideAnyLifetimeAnObjectResolvesOnlyWhenTheRunningContainersAgreeOnIt() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ClockReaderConfig.class)) {
            Clock shared = () -> 7L;
            SpringObjectContainer first = new SpringObjectContainer(context);
            SpringObjectContainer second = new SpringObjectContainer(context);
            first.addInstance(Clock.class, shared);
            second.addInstance(Clock.class, () -> 8L);

            // a run counts while its root lifetime is open
            Lifetime firstRun = first.open("run");
            try {
                assertThat(context.getBean(ClockReader.class).clock()).isSameAs(shared);
                Lifetime secondRun = second.open("run");
                try {
                    assertThatThrownBy(() -> context.getBean(ClockReader.class))
                            .hasRootCauseInstanceOf(IllegalStateException.class)
                            .rootCause().hasMessageContaining("each hold a different");
                } finally {
                    secondRun.close();
                }
                // the second run ended: only the first is running on the context again
                assertThat(context.getBean(ClockReader.class).clock()).isSameAs(shared);
            } finally {
                firstRun.close();
            }
        }
    }

    @Test
    void rejectsScopedLookupWhenTargetScopeIsNotActive() {
        SpringObjectContainer container = SpringObjectContainer.standalone(TestConfig.class);
        container.addClass(ScenarioTracker.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThatThrownBy(() -> feature.getInstance(ScenarioTracker.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("scenario");
        }
    }

    @Configuration
    static class NamedBeansConfig {
        @Bean("sharedService")
        SharedRegistry sharedService() {
            return new SharedRegistry();
        }

        @Bean("runTracker")
        @RunScoped
        AtomicInteger runTracker() {
            return new AtomicInteger(100);
        }

        @Bean("featureSession")
        @FeatureScoped
        BrowserSession featureSession(SharedRegistry sharedService) {
            return new BrowserSession(sharedService);
        }

        @Bean("scenarioTracker")
        @ScenarioScoped
        ScenarioTracker scenarioTracker(SharedRegistry sharedService) {
            return new ScenarioTracker(sharedService);
        }
    }

    @Test
    void findInstanceResolvesNamedSpringBeansAcrossAllPickleFlowScopes() {
        SpringObjectContainer container = SpringObjectContainer.standalone(NamedBeansConfig.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThat(run.findInstance("missingBean")).isEmpty();
            assertThat(run.findInstance("sharedService")).containsInstanceOf(SharedRegistry.class);
            assertThat(run.findInstance("runTracker")).containsInstanceOf(AtomicInteger.class);
            assertThat(feature.findInstance("featureSession")).containsInstanceOf(BrowserSession.class);

            Object firstTracker;
            try (Lifetime scenario1 = feature.open("scenario")) {
                firstTracker = scenario1.findInstance("scenarioTracker").orElseThrow();
                assertThat(scenario1.findInstance("scenarioTracker")).containsSame(firstTracker);
                assertThat(scenario1.findInstance("sharedService"))
                        .containsSame(run.findInstance("sharedService").orElseThrow());
            }
            try (Lifetime scenario2 = feature.open("scenario")) {
                Object secondTracker = scenario2.findInstance("scenarioTracker").orElseThrow();
                assertThat(secondTracker).isNotSameAs(firstTracker);
            }
        }
    }

    @Test
    void registersBaseGlueClassEvenWhenSubclassBeanAlreadyExists() {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(SubGlueConfig.class);
        SpringObjectContainer container = new SpringObjectContainer(context, true);
        container.addClass(BaseGlue.class);

        assertThat(context.containsBeanDefinition("pickleflow.glue." + BaseGlue.class.getName())).isTrue();
        try (Lifetime run = container.open("run")) {
            assertThat(run.getInstance(SubGlue.class)).isNotNull();
        }
    }

    @Test
    @SuppressWarnings("try")
    void enterBindsActiveLifetimeForScopedProxiesAcrossScenarios() {
        SpringObjectContainer container = SpringObjectContainer.standalone(ScopedProxyConfig.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            CounterFacade facade = run.getInstance(CounterFacade.class);
            assertThatThrownBy(facade::increment)
                    .isInstanceOf(ScopeNotActiveException.class);

            try (Lifetime scenario1 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario1.enter()) {
                assertThat(facade.increment()).isEqualTo(1);
                assertThat(facade.increment()).isEqualTo(2);
            }
            assertThatThrownBy(facade::increment)
                    .isInstanceOf(ScopeNotActiveException.class);

            try (Lifetime scenario2 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario2.enter()) {
                assertThat(facade.increment()).isEqualTo(1);
            }
        }
    }

    @Configuration
    static class DuplicateAndRuleConfig {
        @Bean
        Clock firstClock() {
            return () -> 1L;
        }

        @Bean
        Clock secondClock() {
            return () -> 2L;
        }

        @Bean
        @RuleScoped
        AtomicInteger ruleCounter() {
            return new AtomicInteger(42);
        }
    }

    @Test
    @SuppressWarnings("try")
    void enforcesClosedGuardsNestedEnterDuplicateBeanErrorContextCloseFlagAndDisposalErrors() {
        AnnotationConfigApplicationContext externalContext =
                new AnnotationConfigApplicationContext(DuplicateAndRuleConfig.class);
        SpringObjectContainer container = new SpringObjectContainer(externalContext);

        Lifetime leakedChild;
        try (Lifetime run = container.open("run");
             Lifetime rule = run.open("rule")) {
            assertThatThrownBy(() -> run.getInstance(Clock.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Multiple Spring beans");

            leakedChild = rule.open("scenario");
            try (Lifetime.Scope outer = rule.enter()) {
                assertThat(rule.getInstance(AtomicInteger.class).get()).isEqualTo(42);
                Lifetime.Scope nested = leakedChild.enter();
                nested.close();
                nested.close(); // idempotent
                outer.close();
            }
        }
        assertThat(externalContext.isActive()).isTrue();
        externalContext.close();

        leakedChild.close(); // idempotent
        assertThatThrownBy(() -> leakedChild.getInstance(Object.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedChild.findInstance("x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedChild.addInstance(String.class, "v")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedChild.open("scenario")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(leakedChild::enter).isInstanceOf(IllegalStateException.class);

        // Parent close closes still-open child lifetimes and invokes AutoCloseable disposal
        FailingCloseable.CLOSES.set(0);
        SpringObjectContainer failing = SpringObjectContainer.standalone();
        failing.addClass(FailingCloseable.class);
        try (Lifetime run = failing.open("run")) {
            Lifetime child = run.open("feature");
            child.getInstance(FailingCloseable.class);
            // intentionally leave child open so run.close() closes it
        }
        assertThat(FailingCloseable.CLOSES.get()).isEqualTo(1);
    }

    /** Closeable Spring glue verifying disposal via parent close(). */
    public static final class FailingCloseable implements AutoCloseable {
        static final AtomicInteger CLOSES = new AtomicInteger();

        @Override
        public void close() {
            CLOSES.incrementAndGet();
            throw new IllegalStateException("spring-close-boom");
        }
    }
}
