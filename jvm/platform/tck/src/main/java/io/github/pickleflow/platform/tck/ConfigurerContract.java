package io.github.pickleflow.platform.tck;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.tree.Configuring;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The configurer contract: what every {@link Configurer} that gives a scope a framework context does, run as a run
 * runs it, on the engine, as an around of the scope built as the tree builds it. An implementation's test extends this
 * class and gives a run lifetime of its stack, a configurer, and a type of object the context it configures gives.
 *
 * <pre>{@code
 * class SpringTestConfigurerContractTest extends ConfigurerContract {
 *     protected Lifetime newRunLifetime() { return SpringObjectContainer.standalone().open("run"); }
 *     protected Configurer newConfigurer() { return SpringTestConfigurer.of(ShopTest.class); }
 *     protected Class<?> contextObject() { return Till.class; }
 * }
 * }</pre>
 *
 * <p>Scopes are scenarios of a feature. Which objects a context shares between the scopes it serves, and how many
 * contexts it starts, is the framework's own decision; the contract checks only that every scope gets a working one,
 * keeps its own objects, and ends; and that what it keeps for later scopes ends with the run, the next run getting
 * contexts of its own.</p>
 */
public abstract class ConfigurerContract {

    private static final int SIDE_BY_SIDE = 4;

    /**
     * @return a new run lifetime of the implementation's stack, as its object container opens it, given nothing yet;
     *         closed after the test
     */
    protected abstract Lifetime newRunLifetime();

    /**
     * @return a new configurer, configured alike each time
     */
    protected abstract Configurer newConfigurer();

    /**
     * @return a type of object the context the configurer gives a scope provides, one for each context, and the run
     *         lifetime does not
     */
    protected abstract Class<?> contextObject();

    // ------------------------------------------------------------------------------------------------------------
    // One scope
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void glueInAConfiguredScopeFindsTheContextsObjects() {
        List<Object> found = new CopyOnWriteArrayList<>();

        Map<String, Result> results = run(1, scenario("only", lifetime -> {
            found.add(lifetime.getInstance(contextObject()));
            assertThat(lifetime.findInstance(contextObject())).isPresent();
        }));

        assertPassed(results, "only");
        assertThat(found).singleElement().isInstanceOf(contextObject());
    }

    @Test
    void whatTheRunGaveIsStillFoundInAConfiguredScope() {
        Given given = new Given("from the run");
        List<Object> found = new CopyOnWriteArrayList<>();

        Map<String, Result> results = run(1, run -> run.addInstance(Given.class, given),
                scenario("only", lifetime -> found.add(lifetime.getInstance(Given.class))));

        assertPassed(results, "only");
        assertThat(found).containsExactly(given);
    }

    @Test
    void theLifetimeGlueSawEndsWithTheScope() {
        List<Lifetime> seen = new CopyOnWriteArrayList<>();

        Map<String, Result> results = run(1, scenario("only", lifetime -> {
            lifetime.getInstance(contextObject());
            seen.add(lifetime);
        }));

        assertPassed(results, "only");
        assertClosed(seen);
    }

    @Test
    void aFailingScopeEndsAsItFailedAndItsLifetimeStillEnds() {
        AssertionError failure = new AssertionError("the step failed");
        List<Lifetime> seen = new CopyOnWriteArrayList<>();

        Map<String, Result> results = run(1, scenario("failing", lifetime -> {
            lifetime.getInstance(contextObject());
            seen.add(lifetime);
            throw failure;
        }));

        Result result = ended(results, "failing");
        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).isSameAs(failure);
        assertClosed(seen);
    }

    @Test
    void aRetriedScopeIsConfiguredAgainForEachAttempt() {
        AtomicInteger attempts = new AtomicInteger();
        List<Lifetime> seen = new CopyOnWriteArrayList<>();
        Middleware retryOnce = execution -> {
            try {
                execution.proceed();
            } catch (AssertionError first) {
                execution.proceed();
            }
        };

        Policy retry = new Policy("retry once", Map.of(Policy.RERUNS, new Value.Flag(true)), retryOnce);
        Map<String, Result> results = run(1, scenario("retried", List.of(retry), lifetime -> {
            lifetime.getInstance(contextObject());
            seen.add(lifetime);
            if (attempts.incrementAndGet() == 1) {
                throw new AssertionError("the first attempt failed");
            }
        }));

        assertPassed(results, "retried");
        assertThat(attempts).hasValue(2);
        assertClosed(seen);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Several scopes
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void scopesOneAfterAnotherEachGetAWorkingContext() {
        List<Lifetime> seen = new CopyOnWriteArrayList<>();
        Action action = lifetime -> {
            assertThat(lifetime.getInstance(contextObject())).isNotNull();
            seen.add(lifetime);
        };

        Map<String, Result> results = run(1,
                scenario("first", action), scenario("second", action), scenario("third", action));

        assertPassed(results, "first", "second", "third");
        assertThat(seen).hasSize(3);
        assertClosed(seen);
    }

    @Test
    void scopesSideBySideEachGetAWorkingContextAndKeepTheirOwnObjects() {
        CyclicBarrier together = new CyclicBarrier(SIDE_BY_SIDE);
        List<Lifetime> seen = new CopyOnWriteArrayList<>();
        Map<String, Given> kept = new ConcurrentHashMap<>();
        List<Node> scenarios = new ArrayList<>();
        for (int i = 0; i < SIDE_BY_SIDE; i++) {
            String name = "side " + i;
            scenarios.add(scenario(name, lifetime -> {
                Given own = new Given(name);
                lifetime.addInstance(Given.class, own);
                awaitAll(together);
                assertThat(lifetime.getInstance(contextObject())).isNotNull();
                kept.put(name, lifetime.getInstance(Given.class));
                seen.add(lifetime);
            }));
        }

        Map<String, Result> results = run(SIDE_BY_SIDE, scenarios.toArray(Node[]::new));

        assertPassed(results, scenarios.stream().map(node -> node.descriptor().name()).toArray(String[]::new));
        kept.forEach((name, given) -> assertThat(given.name()).as(name).isEqualTo(name));
        assertThat(kept).hasSize(SIDE_BY_SIDE);
        assertClosed(seen);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Runs
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void theNextRunGetsContextsOfItsOwn() {
        List<Object> first = new CopyOnWriteArrayList<>();
        List<Object> second = new CopyOnWriteArrayList<>();

        assertPassed(run(1, scenario("first run", lifetime -> first.add(lifetime.getInstance(contextObject())))),
                "first run");
        assertPassed(run(1, scenario("second run", lifetime -> second.add(lifetime.getInstance(contextObject())))),
                "second run");

        assertThat(first).singleElement().isNotSameAs(second.get(0));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Running
    // ------------------------------------------------------------------------------------------------------------

    /** An object a run or a scope gives. */
    public record Given(String name) {}

    /** What a test gives the run lifetime before the run. */
    @FunctionalInterface
    private interface RunSetup {
        void prepare(Lifetime run);
    }

    private Map<String, Result> run(int parallelism, Node... scenarios) {
        return run(parallelism, run -> { }, scenarios);
    }

    private Map<String, Result> run(int parallelism, RunSetup setup, Node... scenarios) {
        Map<String, Result> results = new ConcurrentHashMap<>();
        Container feature = new Container(
                new Descriptor("feature", Descriptor.Kind.FEATURE, "feature", "feature", null, new Location(1, 1),
                        List.of()),
                parallelism, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenarios));
        try (Lifetime run = newRunLifetime()) {
            setup.prepare(run);
            new DefaultEngine(SIDE_BY_SIDE, Clock.systemUTC()).run(feature, run, event -> {
                if (event instanceof Completed completed) {
                    results.put(completed.node().descriptor().name(), completed.result());
                }
            });
        }
        return results;
    }

    private Container scenario(String name, Action action) {
        return scenario(name, List.of(), action);
    }

    private Container scenario(String name, List<Policy> policies, Action action) {
        Leaf step = new Leaf(
                new Descriptor(name + ":step", Descriptor.Kind.STEP, "step of " + name, null, null,
                        new Location(3, 5), List.of()),
                List.of(), List.of(), List.of(), action);
        return new Container(
                new Descriptor(name, Descriptor.Kind.SCENARIO, name, "scenario", null, new Location(2, 3), List.of()),
                1, OnChildFailure.STOP, policies,
                List.of(new Around("configurer", Around.Kind.CONFIGURER, Configuring.middleware(newConfigurer()))),
                List.of(),
                List.of(step));
    }

    private static void assertPassed(Map<String, Result> results, String... names) {
        for (String name : names) {
            Result result = ended(results, name);
            if (result.status() != Status.PASSED) {
                throw new AssertionError(name + " ended " + result.status(), result.failure());
            }
        }
    }

    private static Result ended(Map<String, Result> results, String name) {
        Result result = results.get(name);
        if (result == null) {
            throw new AssertionError(name + " never ended");
        }
        return result;
    }

    private void assertClosed(List<Lifetime> lifetimes) {
        assertThat(lifetimes).isNotEmpty();
        for (Lifetime lifetime : lifetimes) {
            assertThatThrownBy(() -> lifetime.getInstance(contextObject()))
                    .as("the lifetime glue saw, after its scope ended")
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    private static void awaitAll(CyclicBarrier together) {
        try {
            together.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted waiting for the scopes running side by side", e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new AssertionError("the scopes did not run side by side", e);
        }
    }
}
