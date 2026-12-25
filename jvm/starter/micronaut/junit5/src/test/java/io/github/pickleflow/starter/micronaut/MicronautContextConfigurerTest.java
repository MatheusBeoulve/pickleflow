package io.github.pickleflow.starter.micronaut;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.micronaut.ScenarioScoped;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.runner.RunnerConfigurations;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MicronautContextConfigurerTest {

    @AfterEach
    void cleanupCache() {
        MicronautContextConfigurer.clearCache();
    }

    @Singleton
    static class ContextIdentity {
        private static final AtomicInteger SEQ = new AtomicInteger();
        final int id = SEQ.incrementAndGet();
        final String greeting;

        ContextIdentity(@Value("${scope.greeting:default}") String greeting) {
            this.greeting = greeting;
        }
    }

    @Singleton
    static class ConfigAwareService {
        private final Configuration configuration;

        ConfigAwareService(Configuration configuration) {
            this.configuration = configuration;
        }

        String greeting() {
            return configuration.get("scope.greeting", String.class).orElse("none");
        }
    }

    @Singleton
    @Requires(property = "never.enabled", value = "true")
    static class DisabledMicronautBean {}

    @Singleton
    @Requires(env = "alpha-only")
    static class AlphaOnlyBean {}

    @ScenarioScoped
    static class ScopedState implements AutoCloseable {
        static final AtomicInteger CREATED = new AtomicInteger();
        static final AtomicInteger CLOSED = new AtomicInteger();
        final int id = CREATED.incrementAndGet();

        @Override
        public void close() {
            CLOSED.incrementAndGet();
        }
    }

    static final class PlainGlueSteps implements AutoCloseable {
        static final AtomicInteger CLOSED = new AtomicInteger();
        final ContextIdentity identity;
        final ConfigAwareService configService;
        final ScopedState state;

        PlainGlueSteps(ContextIdentity identity, ConfigAwareService configService, ScopedState state) {
            this.identity = identity;
            this.configService = configService;
            this.state = state;
        }

        @Override
        public void close() {
            CLOSED.incrementAndGet();
        }
    }

    static final class InjectCtorGlue {
        final ContextIdentity identity;

        @Inject
        InjectCtorGlue(ContextIdentity identity) {
            this.identity = identity;
        }

        InjectCtorGlue() {
            this.identity = null;
        }
    }

    static final class AmbiguousCtorGlue {
        AmbiguousCtorGlue(ContextIdentity a) {}

        AmbiguousCtorGlue(ConfigAwareService b) {}
    }

    static final class MissingDepGlue {
        MissingDepGlue(Runnable missing) {}
    }

    static final class CircularA {
        CircularA(CircularB b) {}
    }

    static final class CircularB {
        CircularB(CircularA a) {}
    }

    static final class ThrowingGlue {
        ThrowingGlue(ContextIdentity identity) {
            throw new IllegalArgumentException("micronaut boom: " + identity.greeting);
        }
    }

    @SuppressWarnings("ReferenceEquality")
    private static Middleware configuring(Configurer configurer) {
        return execution -> {
            ConfigurationScope scope = new ConfigurationScope() {
                private @Nullable Lifetime replacement;

                @Override
                public Node node() {
                    return execution.node();
                }

                @Override
                public Lifetime lifetime() {
                    return replacement != null ? replacement : execution.lifetime();
                }

                @Override
                public int attempt() {
                    return execution.attempt();
                }

                @Override
                public @Nullable Status status() {
                    return execution.status();
                }

                @Override
                public @Nullable Throwable failure() {
                    return execution.failure();
                }

                @Override
                public void replaceLifetime(Lifetime replacement) {
                    this.replacement = replacement;
                }
            };
            configurer.configure(scope);
            Lifetime chosen = scope.lifetime();
            if (chosen != execution.lifetime()) {
                execution.proceed(chosen);
            } else {
                execution.proceed();
            }
        };
    }

    private static Lifetime newRootLifetime() {
        return new StubLifetime(null, Map.of(
                Configuration.class, RunnerConfigurations.ofMap(Map.of("app.runner", "pickleflow"))));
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
            return new StubLifetime(this, Map.of());
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            Collections.reverse(closeables);
            for (AutoCloseable c : closeables) {
                try {
                    c.close();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    private static Container scenarioNode(String id, Configurer configurer, Action action) {
        Leaf step = new Leaf(
                new Descriptor(id + ":2", Descriptor.Kind.STEP, "step", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(), action);
        return new Container(
                new Descriptor(id + ":1", Descriptor.Kind.SCENARIO, id, "scenario", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(configuring(configurer)), List.of(), List.of(step));
    }

    @Test
    void cachesContextsByNormalizedKeyAndIsolatesDifferentEnvironmentsAndProperties() {
        MicronautContextConfigurer cfgA1 = MicronautContextConfigurer.builder()
                .environments("dev", "test")
                .properties(Map.of("scope.greeting", "alpha", "extra.flag", "1"))
                .build();
        MicronautContextConfigurer cfgA2 = MicronautContextConfigurer.builder()
                .environments("test", "dev")
                .property("extra.flag", "1")
                .property("scope.greeting", "alpha")
                .build();
        MicronautContextConfigurer cfgB = MicronautContextConfigurer.builder()
                .environments("staging")
                .property("scope.greeting", "beta")
                .build();

        AtomicInteger idA1 = new AtomicInteger();
        AtomicInteger idA2 = new AtomicInteger();
        AtomicInteger idB = new AtomicInteger();

        Container s1 = scenarioNode("a1", cfgA1, lt -> {
            assertThat(lt.getInstance(ConfigAwareService.class).greeting()).isEqualTo("alpha");
            idA1.set(lt.getInstance(ContextIdentity.class).id);
        });
        Container s2 = scenarioNode("a2", cfgA2, lt -> {
            assertThat(lt.getInstance(ContextIdentity.class).greeting).isEqualTo("alpha");
            idA2.set(lt.getInstance(ContextIdentity.class).id);
        });
        Container s3 = scenarioNode("b1", cfgB, lt -> {
            assertThat(lt.getInstance(ContextIdentity.class).greeting).isEqualTo("beta");
            assertThat(lt.getInstance(ApplicationContext.class).getEnvironment().getActiveNames())
                    .contains("staging");
            idB.set(lt.getInstance(ContextIdentity.class).id);
        });

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(s1, s2, s3));

        try (Lifetime root = newRootLifetime()) {
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(run, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
        }
        assertThat(idA1.get()).isEqualTo(idA2.get());
        assertThat(idB.get()).isNotEqualTo(idA1.get());
    }

    @Test
    void rebuildContextAndDirtyAfterEvictAndCloseSafelyEvenWithNestedAndParallelScopes() {
        MicronautContextConfigurer shared = MicronautContextConfigurer.builder()
                .environments("par")
                .property("scope.greeting", "shared")
                .build();
        MicronautContextConfigurer rebuild = MicronautContextConfigurer.builder()
                .environments("par")
                .property("scope.greeting", "shared")
                .rebuildContext(true)
                .build();
        MicronautContextConfigurer dirtyAfter = MicronautContextConfigurer.builder()
                .environments("par")
                .property("scope.greeting", "shared")
                .dirtyAfter(true)
                .build();

        Set<Integer> seenIds = ConcurrentHashMap.newKeySet();
        List<Node> children = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Configurer cfg = (i == 3) ? rebuild : (i == 6) ? dirtyAfter : shared;
            children.add(scenarioNode("m-" + i, cfg, lt -> {
                ContextIdentity id = lt.getInstance(ContextIdentity.class);
                assertThat(id.greeting).isEqualTo("shared");
                seenIds.add(id.id);
            }));
        }

        // Also include a nested feature -> scenario rebuildContext check
        AtomicReference<ApplicationContext> parentCtx = new AtomicReference<>();
        AtomicReference<ApplicationContext> childCtx = new AtomicReference<>();
        Container nestedChild = scenarioNode("nested-rebuild", rebuild, lt -> {
            childCtx.set(lt.getInstance(ApplicationContext.class));
            assertThat(lt.getInstance(ContextIdentity.class).greeting).isEqualTo("shared");
        });
        Container nestedParent = new Container(
                new Descriptor("nested-parent", Descriptor.Kind.FEATURE, "parent", "feature", null,
                        new Location(1, 1), List.of()),
                2, OnChildFailure.STOP, List.of(), arounds(configuring(shared)), List.of(),
                List.of(
                        new Leaf(new Descriptor("p-step", Descriptor.Kind.STEP, "p", null, null,
                                new Location(2, 1), List.of()),
                                List.of(), List.of(), List.of(),
                                lt -> parentCtx.set(lt.getInstance(ApplicationContext.class))),
                        nestedChild));
        children.add(nestedParent);

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                4, OnChildFailure.STOP, List.of(), List.of(), List.of(), children);

        try (Lifetime root = newRootLifetime()) {
            Result result = new DefaultEngine(4, Clock.systemUTC()).run(run, root, e -> {});
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }
        assertThat(seenIds.size()).isGreaterThanOrEqualTo(2);
        assertThat(childCtx.get()).isNotSameAs(parentCtx.get());
        assertThat(childCtx.get().isRunning()).isFalse();
    }

    @Test
    void injectsPlainGlueAndHonorsScopedLifecycleAndMistakeDiagnostics() {
        int createdBefore = ScopedState.CREATED.get();
        int closedBefore = ScopedState.CLOSED.get();
        int glueClosedBefore = PlainGlueSteps.CLOSED.get();

        MicronautContextConfigurer cfg = MicronautContextConfigurer.builder()
                .environments("diag")
                .property("scope.greeting", "diag-ok")
                .build();

        AtomicReference<Lifetime> captured = new AtomicReference<>();
        List<Integer> stateIds = Collections.synchronizedList(new ArrayList<>());

        Container s1 = scenarioNode("d1", cfg, lt -> {
            captured.set(lt);
            PlainGlueSteps steps = lt.getInstance(PlainGlueSteps.class);
            assertThat(steps.identity.greeting).isEqualTo("diag-ok");
            assertThat(steps.configService.greeting()).isEqualTo("diag-ok");
            assertThat(lt.getInstance(InjectCtorGlue.class).identity).isNotNull();
            stateIds.add(steps.state.id);

            // Disabled @Singleton bean must NOT be silently instantiated!
            assertThatThrownBy(() -> lt.getInstance(DisabledMicronautBean.class))
                    .isInstanceOf(NoSuchElementException.class)
                    .hasMessageContaining("looks like a Micronaut bean");
            // Missing constructor dependency names class + param index + type
            assertThatThrownBy(() -> lt.getInstance(MissingDepGlue.class))
                    .isInstanceOf(NoSuchElementException.class)
                    .hasMessageContaining("MissingDepGlue")
                    .hasMessageContaining("parameter 0")
                    .hasMessageContaining("java.lang.Runnable");
            // Ambiguous constructors
            assertThatThrownBy(() -> lt.getInstance(AmbiguousCtorGlue.class))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("multiple constructors");
            // Circular dependency
            assertThatThrownBy(() -> lt.getInstance(CircularA.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Circular dependency");
            // Constructor failure propagates unwrapped
            assertThatThrownBy(() -> lt.getInstance(ThrowingGlue.class))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("micronaut boom: diag-ok");
        });
        Container s2 = scenarioNode("d2", cfg, lt -> {
            stateIds.add(lt.getInstance(PlainGlueSteps.class).state.id);
        });

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "run", "run", null, Location.UNKNOWN, List.of()),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(s1, s2));

        try (Lifetime root = newRootLifetime()) {
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(run, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
        }

        assertThat(stateIds).hasSize(2);
        assertThat(stateIds.get(0)).isNotEqualTo(stateIds.get(1));
        assertThat(ScopedState.CREATED.get() - createdBefore).isEqualTo(2);
        assertThat(ScopedState.CLOSED.get() - closedBefore).isEqualTo(2);
        assertThat(PlainGlueSteps.CLOSED.get() - glueClosedBefore).isEqualTo(2);

        // Builder null validation
        assertThatThrownBy(() -> MicronautContextConfigurer.builder().environments((String[]) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> MicronautContextConfigurer.builder().property(null, "v"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> cfg.configure(null)).isInstanceOf(NullPointerException.class);

        // Closed lifetime checks
        Lifetime closed = captured.get();
        closed.close(); // idempotent
        assertThatThrownBy(() -> closed.getInstance(ContextIdentity.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.findInstance(ContextIdentity.class))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.findInstance("any"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.addInstance(String.class, "x"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.open("scenario"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(closed::enter).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> closed.onClose(() -> {})).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void isolatesNestedDifferentMicronautContextAndDefersClearCacheUntilActiveScopeExits() {
        record ExplicitTag(String value) {}

        record RunnerMarker(String name) {}

        MicronautContextConfigurer.Builder alphaBuilder = MicronautContextConfigurer.builder()
                .environments(" ", "alpha-only", "")
                .property("scope.greeting", "alpha");
        MicronautContextConfigurer alpha = alphaBuilder.build();
        MicronautContextConfigurer beta = MicronautContextConfigurer.builder()
                .environments("beta-only")
                .property("scope.greeting", "beta")
                .build();

        AtomicReference<ApplicationContext> activeAlpha = new AtomicReference<>();
        AtomicReference<String> parentTagAfterChild = new AtomicReference<>();

        Container childBeta = scenarioNode("child-beta", beta, lt -> {
            assertThat(lt.getInstance(ContextIdentity.class).greeting).isEqualTo("beta");
            Configuration cfg = lt.getInstance(Configuration.class);
            assertThat(cfg.get("scope.greeting", String.class)).contains("beta");
            assertThat(cfg.get("app.runner", String.class)).contains("pickleflow");
            assertThat(lt.getInstance(RunnerMarker.class).name()).isEqualTo("pickleflow-runner");
            assertThat(lt.getInstance(ExplicitTag.class).value()).isEqualTo("from-parent");
            lt.addInstance(ExplicitTag.class, new ExplicitTag("from-child"));
            assertThat(lt.getInstance(ExplicitTag.class).value()).isEqualTo("from-child");
            // Alpha-only bean must NOT leak into beta context via getInstance or findInstance
            assertThatThrownBy(() -> lt.getInstance(AlphaOnlyBean.class))
                    .isInstanceOf(NoSuchElementException.class);
            assertThat(lt.findInstance(AlphaOnlyBean.class)).isEmpty();
        });

        Container parentAlpha = new Container(
                new Descriptor("parent-alpha", Descriptor.Kind.FEATURE, "parent-alpha", "feature", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(configuring(alpha)), List.of(),
                List.of(
                        new Leaf(new Descriptor("a1", Descriptor.Kind.STEP, "a1", null, null,
                                new Location(2, 1), List.of()),
                                List.of(), List.of(), List.of(), lt -> {
                                    assertThat(lt.getInstance(AlphaOnlyBean.class)).isNotNull();
                                    lt.addInstance(ExplicitTag.class, new ExplicitTag("from-parent"));
                                    activeAlpha.set(lt.getInstance(ApplicationContext.class));
                                    assertThat(activeAlpha.get().getEnvironment().getActiveNames())
                                            .contains("alpha-only");
                                }),
                        childBeta,
                        new Leaf(new Descriptor("a2", Descriptor.Kind.STEP, "a2", null, null,
                                new Location(3, 1), List.of()),
                                List.of(), List.of(), List.of(), lt -> {
                                    parentTagAfterChild.set(lt.getInstance(ExplicitTag.class).value());
                                    // clearCache() while scope is active must defer close until scope ends
                                    MicronautContextConfigurer.clearCache();
                                    assertThat(activeAlpha.get().isRunning()).isTrue();
                                })));

        try (Lifetime root = newRootLifetime()) {
            root.addInstance(RunnerMarker.class, new RunnerMarker("pickleflow-runner"));
            Result result = new DefaultEngine(1, Clock.systemUTC()).run(parentAlpha, root, e -> {});
            assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        }
        assertThat(parentTagAfterChild.get()).isEqualTo("from-parent");
        assertThat(activeAlpha.get().isRunning()).isFalse();
        // Calling build() again on the same builder produces a valid reusable configurer
        assertThat(alphaBuilder.build()).isNotNull();
    }

    @Test
    void releasesTheContextWhenConfigureFailsAfterAcquiringIt() {
        MicronautContextConfigurer configurer = MicronautContextConfigurer.builder()
                .property("scope.greeting", "failed-configure")
                .build();
        AtomicReference<ApplicationContext> ctx = new AtomicReference<>();
        Container first = scenarioNode("failed-configure", configurer,
                lt -> ctx.set(lt.getInstance(ApplicationContext.class)));
        try (Lifetime root = newRootLifetime()) {
            assertThat(new DefaultEngine(1, Clock.systemUTC()).run(first, root, e -> {}).status())
                    .isEqualTo(Status.PASSED);
        }

        Lifetime closed = newRootLifetime();
        closed.close();
        assertThatThrownBy(() -> configurer.configure(scenarioScope(closed)))
                .isInstanceOf(IllegalStateException.class);

        // An idle context closes on clearCache(); a leaked lease would keep it running
        MicronautContextConfigurer.clearCache();
        assertThat(ctx.get().isRunning()).isFalse();
    }

    @Test
    void aConfigureFailingAfterItsLifetimeIsHandedOverReleasesTheContextOnce() {
        MicronautContextConfigurer configurer = MicronautContextConfigurer.builder()
                .property("scope.greeting", "failed-replace")
                .build();
        Lifetime holderRoot = newRootLifetime();
        AtomicReference<@Nullable Lifetime> held = new AtomicReference<>();
        configurer.configure(scenarioScope(holderRoot, held::set));
        ApplicationContext ctx = Objects.requireNonNull(held.get()).getInstance(ApplicationContext.class);

        Lifetime failingRoot = newRootLifetime();
        assertThatThrownBy(() -> configurer.configure(scenarioScope(failingRoot, replacement -> {
            throw new IllegalStateException("replacing failed");
        }))).hasMessage("replacing failed");
        // closes the failed scope's lifetime a second time, which must not release its lease again
        failingRoot.close();

        // the holder's lease keeps the context running; a double release would have let clearCache() close it
        MicronautContextConfigurer.clearCache();
        assertThat(ctx.isRunning()).isTrue();

        holderRoot.close();
        assertThat(ctx.isRunning()).isFalse();
    }

    @Test
    @SuppressWarnings("try") // the entered scope makes the scenario's beans resolvable, as the engine's does
    void aBoundContextIsGivenBackOnceAfterTheScopesBeansClose() {
        List<String> order = new CopyOnWriteArrayList<>();
        try (ApplicationContext context = ApplicationContext.run()) {
            Lifetime root = newRootLifetime();
            AtomicReference<@Nullable Lifetime> held = new AtomicReference<>();
            MicronautContextConfigurer.bindContext(scenarioScope(root, held::set), context,
                    () -> order.add("released:" + ScopedState.CLOSED.get()));
            Lifetime bound = Objects.requireNonNull(held.get());
            assertThat(bound.getInstance(ApplicationContext.class)).isSameAs(context);
            int closedBefore = ScopedState.CLOSED.get();
            try (Lifetime.Scope ignored = bound.enter()) {
                bound.getInstance(ScopedState.class);
            }

            root.close();
            bound.close();

            assertThat(order).containsExactly("released:" + (closedBefore + 1));
            assertThat(context.isRunning()).isTrue();

            Lifetime failingRoot = newRootLifetime();
            assertThatThrownBy(() -> MicronautContextConfigurer.bindContext(
                    scenarioScope(failingRoot, replacement -> {
                        throw new IllegalStateException("replacing failed");
                    }), context, () -> order.add("released after failing"))).hasMessage("replacing failed");
            failingRoot.close();
            assertThat(order).containsExactly("released:" + (closedBefore + 1), "released after failing");
        }
    }

    @Test
    void aContextStartsWhileOneOfAnotherKeyIsStarting() throws Exception {
        CountDownLatch slowStarting = new CountDownLatch(1);
        CountDownLatch slowMayFinish = new CountDownLatch(1);
        MicronautContextConfigurer slow = MicronautContextConfigurer.builder()
                .property("scope.greeting", "slow-start")
                .customizer((builder, loader, overrides) -> {
                    slowStarting.countDown();
                    await(slowMayFinish);
                })
                .build();
        MicronautContextConfigurer quick = MicronautContextConfigurer.builder()
                .property("scope.greeting", "quick-start")
                .build();
        Lifetime slowRoot = newRootLifetime();
        Lifetime quickRoot = newRootLifetime();

        CompletableFuture<Void> slowConfigured = inThread(() -> slow.configure(scenarioScope(slowRoot, held -> { })));
        try {
            assertThat(slowStarting.await(10, TimeUnit.SECONDS)).isTrue();
            // the slow start holds no lock the quick one waits on
            inThread(() -> quick.configure(scenarioScope(quickRoot, held -> { }))).get(10, TimeUnit.SECONDS);
            assertThat(slowConfigured).isNotDone();
        } finally {
            slowMayFinish.countDown();
        }
        slowConfigured.get(10, TimeUnit.SECONDS);
        slowRoot.close();
        quickRoot.close();
    }

    @Test
    void scopesNeedingAContextWhileItStartsShareThatStart() throws Exception {
        AtomicInteger starts = new AtomicInteger();
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch mayFinish = new CountDownLatch(1);
        MicronautContextConfigurer shared = MicronautContextConfigurer.builder()
                .property("scope.greeting", "shared-start")
                .customizer((builder, loader, overrides) -> {
                    starts.incrementAndGet();
                    starting.countDown();
                    await(mayFinish);
                })
                .build();
        Lifetime firstRoot = newRootLifetime();
        Lifetime secondRoot = newRootLifetime();
        AtomicReference<@Nullable Lifetime> first = new AtomicReference<>();
        AtomicReference<@Nullable Lifetime> second = new AtomicReference<>();

        CompletableFuture<Void> firstConfigured = inThread(() -> shared.configure(scenarioScope(firstRoot, first::set)));
        CompletableFuture<Void> secondConfigured;
        try {
            assertThat(starting.await(10, TimeUnit.SECONDS)).isTrue();
            secondConfigured = inThread(() -> shared.configure(scenarioScope(secondRoot, second::set)));
        } finally {
            mayFinish.countDown();
        }
        firstConfigured.get(10, TimeUnit.SECONDS);
        secondConfigured.get(10, TimeUnit.SECONDS);

        assertThat(starts).hasValue(1);
        assertThat(Objects.requireNonNull(second.get()).getInstance(ApplicationContext.class))
                .isSameAs(Objects.requireNonNull(first.get()).getInstance(ApplicationContext.class));
        firstRoot.close();
        secondRoot.close();
    }

    @Test
    void aContextStartedWhileTheCacheClearsClosesWithItsScope() throws Exception {
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch mayFinish = new CountDownLatch(1);
        MicronautContextConfigurer configurer = MicronautContextConfigurer.builder()
                .property("scope.greeting", "cleared-while-starting")
                .customizer((builder, loader, overrides) -> {
                    starting.countDown();
                    await(mayFinish);
                })
                .build();
        Lifetime root = newRootLifetime();
        AtomicReference<@Nullable Lifetime> held = new AtomicReference<>();

        CompletableFuture<Void> configured = inThread(() -> configurer.configure(scenarioScope(root, held::set)));
        try {
            assertThat(starting.await(10, TimeUnit.SECONDS)).isTrue();
            MicronautContextConfigurer.clearCache();
        } finally {
            mayFinish.countDown();
        }
        configured.get(10, TimeUnit.SECONDS);
        ApplicationContext ctx = Objects.requireNonNull(held.get()).getInstance(ApplicationContext.class);
        assertThat(ctx.isRunning()).isTrue();

        // not cached, as the cache was cleared while it started: it closes when its last scope does
        root.close();
        assertThat(ctx.isRunning()).isFalse();
    }

    /** Runs {@code work} on a new thread with this thread's context class loader, as an engine worker has it. */
    private static CompletableFuture<Void> inThread(Runnable work) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                work.run();
                done.complete(null);
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        thread.setContextClassLoader(Thread.currentThread().getContextClassLoader());
        thread.setDaemon(true);
        thread.start();
        return done;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for the test to go on");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static ConfigurationScope scenarioScope(Lifetime lifetime) {
        return scenarioScope(lifetime, replacement -> {
            throw new AssertionError("a failed configure() must not replace the lifetime");
        });
    }

    private static ConfigurationScope scenarioScope(Lifetime lifetime, Consumer<Lifetime> onReplace) {
        Node node = new Leaf(new Descriptor("direct:1", Descriptor.Kind.SCENARIO, "direct", "scenario", null,
                new Location(1, 1), List.of()), List.of(), List.of(), List.of(), lt -> {});
        return new ConfigurationScope() {
            @Override
            public Node node() {
                return node;
            }

            @Override
            public Lifetime lifetime() {
                return lifetime;
            }

            @Override
            public int attempt() {
                return 1;
            }

            @Override
            public @Nullable Status status() {
                return null;
            }

            @Override
            public @Nullable Throwable failure() {
                return null;
            }

            @Override
            public void replaceLifetime(Lifetime replacement) {
                onReplace.accept(replacement);
            }
        };
    }

    private static List<Around> arounds(Middleware... middleware) {
        return Arrays.stream(middleware).map(m -> new Around("around", m)).toList();
    }
}
