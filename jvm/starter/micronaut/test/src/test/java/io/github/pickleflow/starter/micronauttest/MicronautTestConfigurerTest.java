package io.github.pickleflow.starter.micronauttest;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.tree.Configuring;
import io.github.pickleflow.runner.RunnerConfigurations;
import io.github.pickleflow.starter.micronaut.test.MicronautTestConfigurer;
import io.github.pickleflow.starter.micronauttest.specs.CataloguePrices;
import io.github.pickleflow.starter.micronauttest.specs.Database;
import io.github.pickleflow.starter.micronauttest.specs.KeptLedgerTest;
import io.github.pickleflow.starter.micronauttest.specs.Ledger;
import io.github.pickleflow.starter.micronauttest.specs.LedgerTest;
import io.github.pickleflow.starter.micronauttest.specs.ListenedTest;
import io.github.pickleflow.starter.micronauttest.specs.PriceList;
import io.github.pickleflow.starter.micronauttest.specs.ProvidedTest;
import io.github.pickleflow.starter.micronauttest.specs.RebuiltTest;
import io.github.pickleflow.starter.micronauttest.specs.RecordingListener;
import io.github.pickleflow.starter.micronauttest.specs.ShopTest;
import io.github.pickleflow.starter.micronauttest.specs.Till;
import io.micronaut.context.ApplicationContext;
import io.micronaut.test.annotation.MockBean;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@NullMarked
class MicronautTestConfigurerTest {

    @AfterEach
    void clear() {
        MicronautTestConfigurer.clearCache();
        RecordingListener.EVENTS.clear();
    }

    @Test
    void aScopeSeesTheTestClassPropertiesAndMocks() {
        Result result = run(1, scenario("shop", MicronautTestConfigurer.of(ShopTest.class), lt -> {
            Till till = lt.getInstance(Till.class);
            assertThat(till.ring("apple")).isEqualTo(7);
            assertThat(till.greeting()).isEqualTo("from-test");
            ApplicationContext context = lt.getInstance(ApplicationContext.class);
            assertThat(context.getEnvironment().getActiveNames()).contains("test");
            Configuration configuration = lt.getInstance(Configuration.class);
            assertThat(configuration.get("shop.greeting", String.class)).contains("from-test");
            assertThat(configuration.get("app.runner", String.class)).contains("from-runner");
        }));

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
    }

    /** Glue declaring a mock, which Micronaut Test reads from the test class alone. */
    public static final class MockingGlue {
        public MockingGlue() {}

        @MockBean(CataloguePrices.class)
        PriceList prices() {
            return item -> 3;
        }
    }

    @Test
    void theTestInstanceIsTheScopesGlueOfTheTestClassWithItsMockAligned() {
        List<ShopTest> instances = new CopyOnWriteArrayList<>();
        Action action = lt -> {
            ShopTest glue = lt.getInstance(ShopTest.class);
            assertThat(lt.getInstance(ShopTest.class)).isSameAs(glue);
            assertThat(glue.injectedPrices().price("apple")).isEqualTo(7);
            instances.add(glue);
        };
        Configurer configurer = MicronautTestConfigurer.of(ShopTest.class);

        Result result = run(1, scenario("first", configurer, action), scenario("second", configurer, action));

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(instances).as("a test instance of each scope").hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void glueDeclaringAMockOutsideTheTestClassFailsTheScopeSayingWhere() {
        Result result = run(1, scenario("mocking", MicronautTestConfigurer.of(ShopTest.class),
                lt -> lt.getInstance(MockingGlue.class)));

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("@MockBean on " + MockingGlue.class.getName() + ".prices()")
                .hasMessageContaining(ShopTest.class.getName());
    }

    @Test
    void aTestPropertyProviderGivesTheContextItsProperties() {
        Result result = run(1, scenario("provided", MicronautTestConfigurer.of(ProvidedTest.class), lt -> {
            assertThat(lt.getInstance(Till.class).greeting()).isEqualTo("provided");
            assertThat(lt.getInstance(Till.class).ring("apple")).isEqualTo(1);
            assertThat(lt.getInstance(ApplicationContext.class).getEnvironment().getActiveNames())
                    .contains("provided");
        }));

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
    }

    @Test
    void listenersSeeEachScopeAsATestMethodAndHowItEnded() {
        Configurer configurer = MicronautTestConfigurer.of(ListenedTest.class);
        Result result = run(1,
                scenario("passing", configurer, lt -> {}),
                scenario("failing", configurer, lt -> {
                    throw new IllegalStateException("boom");
                }));
        assertThat(result.status()).isEqualTo(Status.FAILED);
        MicronautTestConfigurer.clearCache();

        assertThat(RecordingListener.EVENTS).containsExactly(
                "beforeTestClass:ListenedTest",
                "beforeTestMethod:passing:method:instance",
                "beforeTestExecution:passing:method:instance",
                "afterTestExecution:passing:method:instance",
                "afterTestMethod:passing:method:instance",
                "beforeTestMethod:failing:method:instance",
                "beforeTestExecution:failing:method:instance",
                "afterTestExecution:failing:method:instance:boom",
                "afterTestMethod:failing:method:instance:boom",
                "afterTestClass:ListenedTest");
    }

    @Test
    void scopesRunningTogetherGetContextsOfTheirOwnThatLaterScopesReuse() {
        Configurer configurer = MicronautTestConfigurer.of(ShopTest.class);
        CountDownLatch bothIn = new CountDownLatch(2);
        Set<ApplicationContext> together = ConcurrentHashMap.newKeySet();
        Action holding = lt -> {
            together.add(lt.getInstance(ApplicationContext.class));
            bothIn.countDown();
            await(bothIn);
        };
        Set<ApplicationContext> later = ConcurrentHashMap.newKeySet();
        // two slots: three starts once one of the scopes holding both ends
        assertThat(run(2, scenario("one", configurer, holding), scenario("two", configurer, holding),
                scenario("three", configurer, lt -> later.add(lt.getInstance(ApplicationContext.class))))
                .status()).isEqualTo(Status.PASSED);

        assertThat(together).hasSize(2);
        assertThat(later).singleElement().isIn(together);
        assertThat(together).as("closed when the run ended").noneMatch(ApplicationContext::isRunning);
    }

    @Test
    void rebuildContextGivesEachScopeAFreshContextClosedAfterIt() {
        Configurer configurer = MicronautTestConfigurer.of(RebuiltTest.class);
        List<ApplicationContext> seen = Collections.synchronizedList(new ArrayList<>());
        Action recording = lt -> seen.add(lt.getInstance(ApplicationContext.class));
        assertThat(run(1, scenario("one", configurer, recording), scenario("two", configurer, recording)).status())
                .isEqualTo(Status.PASSED);

        assertThat(seen).hasSize(2).doesNotHaveDuplicates();
        assertThat(seen).noneMatch(ApplicationContext::isRunning);
    }

    @Test
    void aScopeRunsInATestTransactionRolledBackAfterIt() throws SQLException {
        Result result = run(1, scenario("rolled back", MicronautTestConfigurer.of(LedgerTest.class), lt -> {
            lt.getInstance(Ledger.class).add("apple");
            assertThat(lt.getInstance(Ledger.class).count()).isEqualTo(1);
        }));

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(rows("rolledback")).isZero();
    }

    @Test
    void aTestWithoutRollbackCommitsWhatItsScopeWrites() throws SQLException {
        Result result = run(1, scenario("kept", MicronautTestConfigurer.of(KeptLedgerTest.class),
                lt -> lt.getInstance(Ledger.class).add("pear")));

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(rows("kept")).isEqualTo(1);
    }

    @Test
    void aClassWithoutMicronautTestIsRefused() {
        assertThatThrownBy(() -> MicronautTestConfigurer.of(Till.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@MicronautTest")
                .hasMessageContaining(Till.class.getName());
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private static int rows(String database) throws SQLException {
        try (Connection connection = DriverManager.getConnection(Database.url(database));
             Statement statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM entry")) {
            count.next();
            return count.getInt(1);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for the other scope");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static Result run(int parallelism, Node... scenarios) {
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                parallelism, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(scenarios));
        try (Lifetime root = new StubLifetime(null, Map.of(
                Configuration.class, RunnerConfigurations.ofMap(Map.of("app.runner", "from-runner"))))) {
            return new DefaultEngine(parallelism, Clock.systemUTC()).run(run, root, e -> {});
        }
    }

    private static Container scenario(String name, Configurer configurer, Action action) {
        Leaf step = new Leaf(
                new Descriptor(name + ":2", Descriptor.Kind.STEP, "step", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(), action);
        return new Container(
                new Descriptor(name + ":1", Descriptor.Kind.SCENARIO, name, "scenario", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(),
                List.of(new Around("around", Around.Kind.CONFIGURER, Configuring.middleware(configurer))),
                List.of(), List.of(step));
    }

    private static final class StubLifetime implements Lifetime {
        private final @Nullable StubLifetime parent;
        private final Map<Class<?>, Object> objects = new LinkedHashMap<>();
        private final List<AutoCloseable> closeables = new ArrayList<>();
        private boolean closed;

        StubLifetime(@Nullable StubLifetime parent, Map<Class<?>, Object> initial) {
            this.parent = parent;
            this.objects.putAll(initial);
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            return findInstance(type).orElseThrow(() -> new NoSuchElementException(type.getName()));
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            Object direct = objects.get(type);
            if (direct != null) {
                return Optional.of(type.cast(direct));
            }
            return parent != null ? parent.findInstance(type) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            objects.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {
            closeables.add(resource);
        }

        @Override
        public Lifetime open(String scope) {
            StubLifetime child = new StubLifetime(this, Map.of());
            closeables.add(child);
            return child;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            List<AutoCloseable> reversed = new ArrayList<>(closeables);
            Collections.reverse(reversed);
            RuntimeException failure = null;
            for (AutoCloseable c : reversed) {
                try {
                    c.close();
                } catch (Exception e) {
                    if (failure == null) {
                        failure = new IllegalStateException("closing failed", e);
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }
}
