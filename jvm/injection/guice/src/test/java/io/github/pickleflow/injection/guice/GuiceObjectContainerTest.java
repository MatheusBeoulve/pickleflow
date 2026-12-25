package io.github.pickleflow.injection.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.ProvisionException;
import com.google.inject.ScopeAnnotation;
import com.google.inject.name.Names;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.inject.Named;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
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

class GuiceObjectContainerTest {

    interface Clock {
        long millis();
    }

    record Settings(String baseUrl) {
    }

    @FeatureScoped
    public static final class Browser implements AutoCloseable {
        static final AtomicInteger OPENED = new AtomicInteger();
        final int id = OPENED.incrementAndGet();
        boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }

    @ScenarioScoped
    public static final class Session implements AutoCloseable {
        final List<String> closedLog;
        final String name;

        Session(List<String> closedLog, String name) {
            this.closedLog = closedLog;
            this.name = name;
        }

        @Override
        public void close() {
            closedLog.add(name);
        }
    }

    public static final class CheckoutSteps implements AutoCloseable {
        final Browser browser;
        final Settings settings;
        boolean closed;

        CheckoutSteps(Browser browser, Settings settings) {
            this.browser = browser;
            this.settings = settings;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    public static final class ClockSteps {
        final Clock clock;

        ClockSteps(Clock clock) {
            this.clock = clock;
        }
    }

    @ScenarioScoped
    public static final class ScenarioOnly {
    }

    public static final class ProviderHolder {
        private final Provider<AtomicInteger> counterProvider;

        @Inject
        ProviderHolder(Provider<AtomicInteger> counterProvider) {
            this.counterProvider = counterProvider;
        }

        int next() {
            return counterProvider.get().incrementAndGet();
        }
    }

    @Test
    @SuppressWarnings("try") // scenario.enter() binds the scenario's lifetime, as the engine does running a step
    void glueSharesWhatItsConstructorsTakeWithinTheLifetimeResolvingIt() {
        ObjectContainer container = new GuiceObjectContainer();
        container.addClass(PlacingSteps.class);
        container.addClass(PayingSteps.class);
        container.addClass(ProvidedSteps.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            Basket first;
            try (Lifetime scenario = feature.open("scenario")) {
                first = scenario.getInstance(PlacingSteps.class).basket;
                PayingSteps paying = scenario.getInstance(PayingSteps.class);
                assertThat(paying.basket).isSameAs(first);
                assertThat(paying.receipt.basket).isSameAs(first);
                assertThat(scenario.getInstance(Basket.class)).isSameAs(first);
                ProvidedSteps provided = scenario.getInstance(ProvidedSteps.class);
                try (Lifetime.Scope ignored = scenario.enter()) {
                    assertThat(provided.guiceBaskets.get()).isSameAs(first);
                    assertThat(provided.jakartaBaskets.get()).isSameAs(first);
                }
            }
            assertThat(first.closed).isTrue();
            try (Lifetime scenario = feature.open("scenario")) {
                assertThat(scenario.getInstance(PlacingSteps.class).basket).isNotSameAs(first);
            }
        }
    }

    @Test
    void aModuleScopesAnotherLibrarysAnnotationToAPickleFlowLifetime() {
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bindScope(ForeignScenarioScoped.class, GuiceObjectContainer.lifetimeScope("scenario"));
            }
        }));
        container.addClass(ForeignScopedSteps.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            ForeignScopedSteps first;
            try (Lifetime scenario = feature.open("scenario")) {
                first = scenario.getInstance(ForeignScopedSteps.class);
                assertThat(scenario.getInstance(ForeignScopedSteps.class)).isSameAs(first);
            }
            try (Lifetime scenario = feature.open("scenario")) {
                assertThat(scenario.getInstance(ForeignScopedSteps.class)).isNotSameAs(first);
            }
        }
        assertThatThrownBy(() -> GuiceObjectContainer.lifetimeScope("step"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Target({ElementType.TYPE, ElementType.METHOD})
    @Retention(RetentionPolicy.RUNTIME)
    @ScopeAnnotation
    public @interface ForeignScenarioScoped {}

    @ForeignScenarioScoped
    public static final class ForeignScopedSteps {
        @Inject
        ForeignScopedSteps() {}
    }

    @Test
    void whatAModuleBindsKeepsItsBindingWhenGlueTakesIt() {
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(Stamp.class);
            }
        }));
        container.addClass(StampingSteps.class);

        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            StampingSteps steps = scenario.getInstance(StampingSteps.class);
            assertThat(steps.first).isNotSameAs(steps.second);
        }
    }

    public static final class Basket implements AutoCloseable {
        boolean closed;

        public Basket() {}

        @Override
        public void close() {
            closed = true;
        }
    }

    public static final class Receipt {
        final Basket basket;

        @Inject
        Receipt(Basket basket) {
            this.basket = basket;
        }
    }

    public static final class PlacingSteps {
        final Basket basket;

        public PlacingSteps(Basket basket) {
            this.basket = basket;
        }
    }

    public static final class PayingSteps {
        final Basket basket;
        final Receipt receipt;

        public PayingSteps(Basket basket, Receipt receipt) {
            this.basket = basket;
            this.receipt = receipt;
        }
    }

    public static final class ProvidedSteps {
        final Provider<Basket> guiceBaskets;
        final jakarta.inject.Provider<Basket> jakartaBaskets;

        public ProvidedSteps(Provider<Basket> guiceBaskets, jakarta.inject.Provider<Basket> jakartaBaskets) {
            this.guiceBaskets = guiceBaskets;
            this.jakartaBaskets = jakartaBaskets;
        }
    }

    public static final class Stamp {
        @Inject
        Stamp() {}
    }

    public static final class StampingSteps {
        final Stamp first;
        final Stamp second;

        public StampingSteps(Stamp first, Stamp second) {
            this.first = first;
            this.second = second;
        }
    }

    @Test
    void constructsGlueWithDependenciesAndRespectsHierarchicalScopes() {
        ObjectContainer container = new GuiceObjectContainer();
        container.addClass(CheckoutSteps.class);
        container.addClass(Browser.class);
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            CheckoutSteps first;
            try (Lifetime scenario = feature.open("scenario")) {
                first = scenario.getInstance(CheckoutSteps.class);
                assertThat(first.settings.baseUrl()).isEqualTo("https://shop.test");
                assertThat(first.browser).isSameAs(feature.getInstance(Browser.class));
                assertThat(scenario.getInstance(CheckoutSteps.class)).isSameAs(first);
            }
            assertThat(first.closed).isTrue();
            assertThat(first.browser.closed).isFalse();

            try (Lifetime scenario2 = feature.open("scenario")) {
                CheckoutSteps second = scenario2.getInstance(CheckoutSteps.class);
                assertThat(second).isNotSameAs(first);
                assertThat(second.browser).isSameAs(first.browser);
            }
        }
    }

    @Test
    void closesChildrenAndAutoCloseablesInReverseCreationOrder() {
        List<String> closedOrder = Collections.synchronizedList(new ArrayList<>());
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(Browser.class);
            }
        }));
        container.addClass(CheckoutSteps.class);
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        Lifetime run = container.open("run");
        Lifetime feature = run.open("feature");
        Lifetime scenario = feature.open("scenario");
        scenario.addInstance(Session.class, new Session(closedOrder, "added-not-auto-closed"));
        CheckoutSteps steps = scenario.getInstance(CheckoutSteps.class);

        run.close();
        run.close();

        assertThat(steps.closed).isTrue();
        assertThat(steps.browser.closed).isTrue();
        assertThat(closedOrder).isEmpty();
        assertThatThrownBy(() -> run.getInstance(Browser.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> scenario.getInstance(CheckoutSteps.class)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closesHandedOverResourcesInReverseOrderAfterTheLifetimesOwnObjects() {
        List<String> closedOrder = Collections.synchronizedList(new ArrayList<>());
        ObjectContainer container = new GuiceObjectContainer();
        container.addClass(CheckoutSteps.class);
        container.addClass(Browser.class);
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            Lifetime scenario = feature.open("scenario");
            scenario.onClose(() -> closedOrder.add("first"));
            CheckoutSteps steps = scenario.getInstance(CheckoutSteps.class);
            scenario.onClose(() -> closedOrder.add("second, steps closed " + steps.closed));

            scenario.close();
            scenario.close();

            assertThat(closedOrder).containsExactly("second, steps closed true", "first");
            assertThatThrownBy(() -> scenario.onClose(() -> { })).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void findsSharedAndCreatedObjectsWithoutCreatingAny() {
        AtomicInteger shared = new AtomicInteger(7);
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(AtomicInteger.class).toInstance(shared);
                bind(ScenarioOnly.class);
            }
        }));
        container.addClass(Browser.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThat(feature.findInstance(AtomicInteger.class)).containsSame(shared);
            assertThat(feature.findInstance(Browser.class)).as("a feature object not created yet").isEmpty();
            assertThat(feature.findInstance(ScenarioOnly.class)).as("a scoped binding").isEmpty();

            Browser browser = feature.getInstance(Browser.class);

            assertThat(feature.findInstance(Browser.class)).containsSame(browser);
        }
    }

    @Test
    void instancesAddedToLifetimeShadowOuterAndSupportAssignableLookup() {
        ObjectContainer container = new GuiceObjectContainer();
        container.addInstance(Settings.class, new Settings("https://shop.test"));
        Clock outerClock = () -> 10L;
        Clock innerClock = () -> 42L;

        try (Lifetime run = container.open("run")) {
            assertThat(run.getInstance(Record.class)).isInstanceOf(Settings.class);
            run.addInstance(Clock.class, outerClock);
            try (Lifetime feature = run.open("feature")) {
                assertThat(feature.getInstance(Clock.class)).isSameAs(outerClock);
                feature.addInstance(Clock.class, innerClock);
                try (Lifetime scenario = feature.open("scenario")) {
                    assertThat(scenario.getInstance(Clock.class)).isSameAs(innerClock);
                }
            }
            assertThat(run.getInstance(Clock.class)).isSameAs(outerClock);
        }
    }

    @Test
    void supportsConcurrentSiblingLifetimesOnVirtualThreads() throws Exception {
        ObjectContainer container = new GuiceObjectContainer();
        container.addClass(CheckoutSteps.class);
        container.addClass(Browser.class);
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature");
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch ready = new CountDownLatch(2);
            Future<CheckoutSteps> f1 = executor.submit(() -> {
                try (Lifetime s1 = feature.open("scenario")) {
                    ready.countDown();
                    ready.await();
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

    @Test
    void rejectsUnknownScopesAndLateMutations() {
        ObjectContainer container = new GuiceObjectContainer();
        assertThatThrownBy(() -> container.open("unknown")).isInstanceOf(IllegalArgumentException.class);
        try (Lifetime run = container.open("run")) {
            assertThatThrownBy(() -> container.addClass(Browser.class)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> container.addInstance(Settings.class, new Settings("x")))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> run.open("unknown")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> run.getInstance(Clock.class)).isInstanceOf(NoSuchElementException.class);
        }
    }

    @Test
    void constructorInjectsPerLifetimeAddedInstanceAndShadowsOuter() {
        ObjectContainer container = new GuiceObjectContainer();
        container.addClass(ClockSteps.class);
        Clock runClock = () -> 100L;
        Clock featureClock = () -> 200L;

        try (Lifetime run = container.open("run")) {
            run.addInstance(Clock.class, runClock);
            try (Lifetime feature1 = run.open("feature");
                 Lifetime scenario1 = feature1.open("scenario")) {
                assertThat(scenario1.getInstance(ClockSteps.class).clock.millis()).isEqualTo(100L);
            }
            try (Lifetime feature2 = run.open("feature")) {
                feature2.addInstance(Clock.class, featureClock);
                try (Lifetime scenario2 = feature2.open("scenario")) {
                    assertThat(scenario2.getInstance(ClockSteps.class).clock.millis()).isEqualTo(200L);
                }
            }
        }
    }

    @Test
    void rejectsScopedLookupWhenTargetScopeIsNotActive() {
        ObjectContainer container = new GuiceObjectContainer();
        container.addClass(ScenarioOnly.class);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThatThrownBy(() -> feature.getInstance(ScenarioOnly.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("scenario");
        }
    }

    @Test
    void findInstanceResolvesNamedBindingsAcrossScopesAndRejectsAmbiguousNames() {
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(String.class).annotatedWith(Names.named("env")).toInstance("staging");
                bind(AtomicInteger.class).annotatedWith(Names.named("counter")).to(AtomicInteger.class)
                        .in(ScenarioScoped.class);
                bind(Browser.class).annotatedWith(new NamedLiteral("browser")).to(Browser.class)
                        .in(FeatureScoped.class);
            }
        }));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            assertThat(run.findInstance("missing")).isEmpty();
            assertThat(run.findInstance("env")).contains("staging");
            Object browser = feature.findInstance("browser").orElseThrow();

            Object c1;
            try (Lifetime s1 = feature.open("scenario")) {
                c1 = s1.findInstance("counter").orElseThrow();
                assertThat(s1.findInstance("counter")).containsSame(c1);
                assertThat(s1.findInstance("browser")).containsSame(browser);
            }
            try (Lifetime s2 = feature.open("scenario")) {
                Object c2 = s2.findInstance("counter").orElseThrow();
                assertThat(c2).isNotSameAs(c1);
            }
        }

        ObjectContainer ambiguous = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(String.class).annotatedWith(Names.named("dup")).toInstance("a");
                bind(Integer.class).annotatedWith(Names.named("dup")).toInstance(1);
            }
        }));
        try (Lifetime run = ambiguous.open("run")) {
            assertThatThrownBy(() -> run.findInstance("dup"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("dup");
        }
    }

    @SuppressWarnings("ClassExplicitlyAnnotation")
    private record NamedLiteral(String value) implements Named {
        @Override
        public Class<? extends Annotation> annotationType() {
            return Named.class;
        }
    }

    @Test
    void skipsDuplicateBindingWhenUserModuleAlreadyBindsGlueClass() {
        ClockSteps custom = new ClockSteps(() -> 77L);
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(ClockSteps.class).toInstance(custom);
            }
        }));
        container.addClass(ClockSteps.class);

        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            assertThat(scenario.getInstance(ClockSteps.class)).isSameAs(custom);
            assertThat(scenario.getInstance(ClockSteps.class).clock.millis()).isEqualTo(77L);
        }
    }

    @Test
    @SuppressWarnings("try")
    void enterBindsActiveLifetimeForScopedProvidersAcrossScenarios() {
        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(AtomicInteger.class).in(ScenarioScoped.class);
                bind(ProviderHolder.class);
            }
        }));

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            ProviderHolder holder = run.getInstance(ProviderHolder.class);
            assertThatThrownBy(holder::next).isInstanceOf(ProvisionException.class);

            try (Lifetime scenario1 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario1.enter()) {
                assertThat(holder.next()).isEqualTo(1);
                assertThat(holder.next()).isEqualTo(2);
            }
            assertThatThrownBy(holder::next).isInstanceOf(ProvisionException.class);

            try (Lifetime scenario2 = feature.open("scenario");
                 Lifetime.Scope ignored = scenario2.enter()) {
                assertThat(holder.next()).isEqualTo(1);
            }
        }
    }

    @Test
    @SuppressWarnings("try")
    void enforcesClosedLifetimeGuardsNestedEnterIdempotencyRuleScopeAndCloseErrors() {
        // Invalid Guice module wraps CreationException in IllegalArgumentException
        ObjectContainer broken = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(Clock.class); // interface with no implementation
            }
        }));
        assertThatThrownBy(() -> broken.open("run")).isInstanceOf(IllegalArgumentException.class);

        ObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                bind(AtomicInteger.class).in(RuleScoped.class);
                bind(ProviderHolder.class);
            }
        }));

        Lifetime leakedChild;
        try (Lifetime run = container.open("run");
             Lifetime rule = run.open("rule")) {
            leakedChild = rule.open("scenario");
            try (Lifetime.Scope outer = rule.enter()) {
                ProviderHolder holder = rule.getInstance(ProviderHolder.class);
                assertThat(holder.next()).isEqualTo(1);

                Lifetime.Scope nested = leakedChild.enter();
                assertThat(holder.next()).isEqualTo(2);
                nested.close();
                nested.close(); // idempotent

                assertThat(holder.next()).isEqualTo(3);
                outer.close();
            }
        }
        // run.close() closed rule and leakedChild; idempotent close() does nothing
        leakedChild.close();

        assertThatThrownBy(() -> leakedChild.getInstance(Object.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedChild.findInstance("x")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedChild.addInstance(String.class, "v")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedChild.open("scenario")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(leakedChild::enter).isInstanceOf(IllegalStateException.class);

        // AutoCloseable failure propagation and suppression across child and parent lifetimes
        ObjectContainer failingClose = new GuiceObjectContainer();
        failingClose.addClass(FailingCloseable.class);
        assertThatThrownBy(() -> {
            try (Lifetime run = failingClose.open("run")) {
                run.getInstance(FailingCloseable.class);
                Lifetime child = run.open("feature");
                child.getInstance(FailingCloseable.class);
                // intentionally leave child open so run.close() closes both
            }
        }).isInstanceOf(IllegalStateException.class)
                .hasMessage("close-boom");
    }

    /** Closeable glue throwing on close to test disposal error handling. */
    public static final class FailingCloseable implements AutoCloseable {
        @Override
        public void close() {
            throw new IllegalStateException("close-boom");
        }
    }

    @Test
    void configuresUserModulesOnlyOnce() {
        AtomicInteger configureCount = new AtomicInteger();
        GuiceObjectContainer container = new GuiceObjectContainer(List.of(new AbstractModule() {
            @Override
            protected void configure() {
                configureCount.incrementAndGet();
                bind(String.class).toInstance("hello");
            }
        }));
        try (Lifetime run = container.open("run")) {
            assertThat(run.getInstance(String.class)).isEqualTo("hello");
        }
        assertThat(configureCount.get()).isEqualTo(1);
    }
}
