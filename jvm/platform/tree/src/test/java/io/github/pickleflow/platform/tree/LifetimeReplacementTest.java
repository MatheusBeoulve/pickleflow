package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LifetimeReplacementTest {

    private static final ThreadLocal<@Nullable String> ACTIVE_ID = new ThreadLocal<>();

    private static final class MapLifetime implements Lifetime {
        private final String id;
        private final @Nullable MapLifetime parent;
        private final Map<Class<?>, Object> objects = new LinkedHashMap<>();
        private final List<AutoCloseable> closeables = new ArrayList<>();
        private boolean closed;
        final List<String> events = Collections.synchronizedList(new ArrayList<>());

        MapLifetime(String id, @Nullable MapLifetime parent) {
            this.id = id;
            this.parent = parent;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            return findInstance(type).orElseThrow(() -> new NoSuchElementException(type.getName()));
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            if (closed) {
                throw new IllegalStateException("closed: " + id);
            }
            Object direct = objects.get(type);
            if (direct != null) {
                return Optional.of(type.cast(direct));
            }
            return parent != null ? parent.findInstance(type) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            if (closed) {
                throw new IllegalStateException("closed: " + id);
            }
            objects.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {
            if (closed) {
                throw new IllegalStateException("closed: " + id);
            }
            closeables.add(resource);
        }

        @Override
        public Lifetime open(String scope) {
            if (closed) {
                throw new IllegalStateException("closed: " + id);
            }
            return new MapLifetime(id + "/" + scope, this);
        }

        @Override
        public Scope enter() {
            if (closed) {
                throw new IllegalStateException("closed: " + id);
            }
            String prev = ACTIVE_ID.get();
            ACTIVE_ID.set(id);
            events.add("enter:" + id);
            return () -> {
                events.add("exit:" + id);
                if (prev == null) {
                    ACTIVE_ID.remove();
                } else {
                    ACTIVE_ID.set(prev);
                }
            };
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

    private static Middleware configuring(Configurer configurer) {
        return execution -> {
            ExecutionConfigurationScope scope = new ExecutionConfigurationScope(execution);
            try {
                configurer.configure(scope);
            } finally {
                scope.finish();
            }
            Lifetime replacement = scope.replacement();
            if (replacement != null) {
                execution.proceed(replacement);
            } else {
                execution.proceed();
            }
        };
    }

    @Test
    void replacementLifetimeIsEnteredAndSeenBySubsequentConfigurersAroundsAndChildren() {
        List<String> observed = Collections.synchronizedList(new ArrayList<>());
        MapLifetime root = new MapLifetime("root", null);
        MapLifetime replacement = new MapLifetime("replaced", root);
        replacement.addInstance(String.class, "from-replacement");

        Middleware first = configuring(scope -> {
            scope.lifetime().onClose(replacement);
            scope.replaceLifetime(replacement);
            // Second replaceLifetime in same configure() wins cleanly
            scope.replaceLifetime(replacement);
        });
        Middleware second = configuring(scope -> {
            observed.add("second-cfg:" + scope.lifetime().getInstance(String.class) + ":" + ACTIVE_ID.get());
        });
        Middleware around = execution -> {
            observed.add("around:" + execution.lifetime().getInstance(String.class) + ":" + ACTIVE_ID.get());
            execution.proceed();
        };

        Leaf step = new Leaf(
                new Descriptor("s:2", Descriptor.Kind.STEP, "step", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> observed.add("step:" + lifetime.getInstance(String.class) + ":" + ACTIVE_ID.get()));
        Container feature = new Container(
                new Descriptor("s:1", Descriptor.Kind.FEATURE, "f", "feature", null, new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(first, second, around), List.of(), List.of(step));

        Result result = new DefaultEngine(2, Clock.systemUTC()).run(feature, root, event -> {});
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(observed).containsExactly(
                "second-cfg:from-replacement:replaced",
                "around:from-replacement:replaced",
                "step:from-replacement:replaced"
        );
        assertThat(ACTIVE_ID.get()).isNull();
        assertThat(replacement.closed).isTrue();
    }

    @Test
    void replacementLifetimeExitsThreadBindingEvenWhenStepFails() {
        MapLifetime root = new MapLifetime("root", null);
        MapLifetime replacement = new MapLifetime("replaced", root);

        Middleware cfg = configuring(scope -> {
            scope.lifetime().onClose(replacement);
            scope.replaceLifetime(replacement);
        });
        Leaf failingStep = new Leaf(
                new Descriptor("s:2", Descriptor.Kind.STEP, "boom", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    assertThat(ACTIVE_ID.get()).isEqualTo("replaced");
                    throw new IllegalStateException("step failed");
                });
        Container scenario = new Container(
                new Descriptor("s:1", Descriptor.Kind.SCENARIO, "s", "scenario", null, new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(cfg), List.of(), List.of(failingStep));

        Result result = new DefaultEngine(2, Clock.systemUTC()).run(scenario, root, event -> {});
        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(ACTIVE_ID.get()).isNull();
        assertThat(replacement.closed).isTrue();
    }

    @Test
    void parallelChildScenariosInheritReplacedParentLifetimeOnVirtualThreads() {
        MapLifetime root = new MapLifetime("root", null);
        MapLifetime replacement = new MapLifetime("parent-replaced", root);
        replacement.addInstance(String.class, "shared-context-value");

        Middleware cfg = configuring(scope -> {
            scope.lifetime().onClose(replacement);
            scope.replaceLifetime(replacement);
        });

        List<String> values = Collections.synchronizedList(new ArrayList<>());
        List<Node> children = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            int idx = i;
            children.add(new Leaf(
                    new Descriptor("s:" + idx, Descriptor.Kind.STEP, "s" + idx, "scenario", null,
                            new Location(idx + 1, 1), List.of()),
                    List.of(), List.of(), List.of(),
                    lifetime -> values.add(lifetime.getInstance(String.class) + ":" + ACTIVE_ID.get())));
        }
        Container feature = new Container(
                new Descriptor("f:1", Descriptor.Kind.FEATURE, "parallel", "feature", null,
                        new Location(1, 1), List.of()),
                4, OnChildFailure.CONTINUE, List.of(), arounds(cfg), List.of(), children);

        Result result = new DefaultEngine(4, Clock.systemUTC()).run(feature, root, event -> {});
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(values).hasSize(8);
        assertThat(values).allSatisfy(v -> assertThat(v).startsWith("shared-context-value:parent-replaced/scenario"));
        assertThat(replacement.closed).isTrue();
    }

    @Test
    void rejectsCallingReplaceLifetimeAfterConfigureReturnsOrWithNullOrClosedLifetime() {
        AtomicReference<ConfigurationScope> leakedScope = new AtomicReference<>();
        MapLifetime root = new MapLifetime("root", null);
        MapLifetime closed = new MapLifetime("closed", root);
        closed.close();

        Middleware leak = configuring(leakedScope::set);
        Leaf ok = new Leaf(
                new Descriptor("s:2", Descriptor.Kind.STEP, "ok", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container c1 = new Container(
                new Descriptor("s:1", Descriptor.Kind.SCENARIO, "s", "scenario", null, new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(leak), List.of(), List.of(ok));
        assertThat(new DefaultEngine(1, Clock.systemUTC()).run(c1, root, e -> {}).status()).isEqualTo(Status.PASSED);
        assertThatThrownBy(() -> leakedScope.get().replaceLifetime(root))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> leakedScope.get().replaceLifetime(null))
                .isInstanceOf(NullPointerException.class);

        Middleware useClosed = configuring(scope -> scope.replaceLifetime(closed));
        Container c2 = new Container(
                new Descriptor("s:3", Descriptor.Kind.SCENARIO, "s2", "scenario", null, new Location(3, 1), List.of()),
                1, OnChildFailure.STOP, List.of(), arounds(useClosed), List.of(), List.of(ok));
        Result failed = new DefaultEngine(1, Clock.systemUTC()).run(c2, root, e -> {});
        assertThat(failed.status()).isEqualTo(Status.FAILED);
        assertThat(failed.failure()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void retriesRunConfigurerFreshlyOnEachAttemptAndClosePreviousReplacement() {
        AtomicInteger configured = new AtomicInteger();
        AtomicInteger closedCount = new AtomicInteger();
        MapLifetime root = new MapLifetime("root", null);

        Middleware cfg = configuring(scope -> {
            int attempt = configured.incrementAndGet();
            MapLifetime rep = new MapLifetime("attempt-" + attempt, root);
            rep.addInstance(Integer.class, attempt);
            scope.lifetime().onClose(() -> {
                rep.close();
                closedCount.incrementAndGet();
            });
            scope.replaceLifetime(rep);
        });
        Middleware retryOnce = execution -> {
            try {
                execution.proceed();
            } catch (RuntimeException first) {
                execution.proceed();
            }
        };
        Leaf flaky = new Leaf(
                new Descriptor("s:2", Descriptor.Kind.STEP, "flaky", null, null, new Location(2, 1), List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    if (lifetime.getInstance(Integer.class) == 1) {
                        throw new RuntimeException("transient");
                    }
                });
        Policy retrying = new Policy("retry once", Map.of(Policy.RERUNS, new Value.Flag(true)), retryOnce);
        Container scenario = new Container(
                new Descriptor("s:1", Descriptor.Kind.SCENARIO, "flaky", "scenario", null,
                        new Location(1, 1), List.of()),
                1, OnChildFailure.STOP, List.of(retrying), arounds(cfg), List.of(), List.of(flaky));

        Result result = new DefaultEngine(1, Clock.systemUTC()).run(scenario, root, e -> {});
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(configured.get()).isEqualTo(2);
        assertThat(closedCount.get()).isEqualTo(2);
    }

    @Test
    void defaultConfigurationScopeAndExecutionRejectUnsupportedLifetimeReplacement() {
        MapLifetime root = new MapLifetime("root", null);
        MapLifetime other = new MapLifetime("other", root);
        ConfigurationScope minimal = new ConfigurationScope() {
            @Override
            public Node node() {
                throw new UnsupportedOperationException();
            }

            @Override
            public Lifetime lifetime() {
                return root;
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
            public void onRunEnd(AutoCloseable resource) {
                // run directly, with no run to end
            }
        };
        assertThatThrownBy(() -> minimal.replaceLifetime(other))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> minimal.replaceLifetime(null))
                .isInstanceOf(NullPointerException.class);

        Execution minimalExec = new Execution() {
            @Override
            public Node node() {
                throw new UnsupportedOperationException();
            }

            @Override
            public Lifetime lifetime() {
                return root;
            }

            @Override
            public void onRunEnd(AutoCloseable resource) {
                // run directly, with no run to end
            }

            @Override
            public void publish(String type, Map<String, Value> data, @Nullable Content content) {
                // run directly, with no one to tell
            }

            @Override
            public void proceed() {}
        };
        assertThatThrownBy(() -> minimalExec.proceed(other))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> minimalExec.proceed(null))
                .isInstanceOf(NullPointerException.class);
    }

    private static List<Around> arounds(Middleware... middleware) {
        return Arrays.stream(middleware).map(m -> new Around("around", Around.Kind.AROUND, m)).toList();
    }
}
