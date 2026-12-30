package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.testing.TestLifetime;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Publisher;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.platform.runtime.internal.ConstraintPool;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link DefaultEngine} against the contract of {@link Node} and {@link io.github.pickleflow.platform.api.Engine#run}: one or
 * more tests per rule.
 */
@Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class DefaultEngineTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC);
    private static final Action PASS = lifetime -> { };

    private final Recorder events = new Recorder();
    private final TestLifetime run = TestLifetime.root();
    private final DefaultEngine engine = new DefaultEngine(4, CLOCK);

    @Nested
    class Lifecycle {

        @Test
        void eachNodePublishesStartedAndFinishedPerAttemptThenCompletedOnce() {
            Result result = engine.run(container("feature", "feature", 1, OnChildFailure.CONTINUE,
                    container("scenario", "scenario", 1, OnChildFailure.STOP, leaf("step", PASS))), run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.lines()).containsExactly(
                    "started feature#1", "started scenario#1", "started step#1",
                    "finished step#1 PASSED", "completed step PASSED x1",
                    "finished scenario#1 PASSED", "completed scenario PASSED x1",
                    "finished feature#1 PASSED", "completed feature PASSED x1");
            assertThat(events.events()).allMatch(event -> event.timestamp().equals(CLOCK.instant()));
        }

        @Test
        void aNodeWithAScopeOpensItsLifetimeInTheEnclosingOneAndClosesItBeforeFinished() {
            List<String> seen = Collections.synchronizedList(new ArrayList<>());
            Action step = lifetime -> seen.add(((TestLifetime) lifetime).scope());

            engine.run(container("feature", "feature", 1, OnChildFailure.CONTINUE,
                    container("scenario", "scenario", 1, OnChildFailure.STOP,
                            leaf("own", "step", step), leaf("none", null, step))), run, events);

            assertThat(run.log()).containsExactly("open feature", "open scenario", "open step", "close step",
                    "close scenario", "close feature");
            assertThat(seen).as("a node opening no lifetime runs in the nearest")
                    .containsExactly("step", "scenario");
        }

        @Test
        void theRootRunsInTheGivenLifetimeAndMayHavePolicies() {
            AtomicReference<@Nullable Lifetime> policyLifetime = new AtomicReference<>();
            Middleware policy = execution -> {
                policyLifetime.set(execution.lifetime());
                execution.proceed();
            };

            Result result = engine.run(new Leaf(descriptor("root", null), policies(policy), List.of(), List.of(), PASS),
                    run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(policyLifetime.get()).isSameAs(run);
            assertThat(run.log()).isEmpty();
        }
    }

    @Nested
    class RunEnd {

        @Test
        void whatAMiddlewareHandsToTheRunClosesWhenTheRunLifetimeClosesOnceAfterTheScopesEnded() {
            List<String> closed = Collections.synchronizedList(new ArrayList<>());
            AutoCloseable release = () -> closed.add("released");
            Middleware handing = execution -> {
                execution.onRunEnd(release);
                execution.proceed();
            };

            engine.run(container("feature", "feature", 2, OnChildFailure.CONTINUE,
                    withArounds(container("first", "scenario", 1, OnChildFailure.STOP, leaf("a", PASS)), handing),
                    withPolicies(container("second", "scenario", 1, OnChildFailure.STOP, leaf("b", PASS)), handing)),
                    run, events);

            assertThat(closed).as("the run lifetime is open until its caller closes it").isEmpty();
            assertThat(run.log()).doesNotContain("close run");
            run.close();
            assertThat(closed).as("handed by two nodes, closed once").containsExactly("released");
        }

        @Test
        void handingNullToTheRunFailsTheNode() {
            Middleware handingNull = execution -> execution.onRunEnd(null);

            Result result = engine.run(withArounds(leaf("step", PASS), handingNull), run, events);

            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure()).isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    class Policies {

        @Test
        void eachProceedStartsAnAttempt() {
            AtomicInteger calls = new AtomicInteger();
            Middleware retry = execution -> {
                for (int i = 0; ; i++) {
                    try {
                        execution.proceed();
                        return;
                    } catch (AssertionError e) {
                        if (i == 2) {
                            throw e;
                        }
                    }
                }
            };
            Action flaky = lifetime -> {
                if (calls.incrementAndGet() == 1) {
                    throw new AssertionError("flaky");
                }
            };

            Result result = engine.run(withPolicies(leaf("step", flaky), retry), run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.lines()).containsExactly("started step#1", "finished step#1 FAILED",
                    "started step#2", "finished step#2 PASSED", "completed step PASSED x2");
        }

        @Test
        void returningWithoutProceedingSkipsTheNodeAndEverythingInIt() {
            Middleware never = execution -> { };

            Result result = engine.run(withPolicies(container("scenario", "scenario", 1, OnChildFailure.STOP,
                    leaf("step", PASS)), never), run, events);

            assertThat(result.status()).isEqualTo(Status.SKIPPED);
            assertThat(events.lines()).containsExactly("completed step SKIPPED x0", "completed scenario SKIPPED x0");
            assertThat(run.log()).isEmpty();
        }

        @Test
        void aPolicyReturningAfterAFailedAttemptHasDealtWithIt() {
            Middleware allowFailure = execution -> {
                try {
                    execution.proceed();
                } catch (AssertionError ignored) {
                    // allowed to fail
                }
            };

            Result result = engine.run(withPolicies(leaf("step", fail("no")), allowFailure), run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.lines()).containsExactly("started step#1", "finished step#1 FAILED",
                    "completed step PASSED x1");
        }

        @Test
        void whatPoliciesThrowIsHowTheNodeEnds() {
            Middleware timeout = execution -> {
                execution.proceed();
                throw new IllegalStateException("too slow");
            };
            Middleware pending = execution -> {
                throw new PendingException("later");
            };

            Result failed = engine.run(withPolicies(leaf("slow", PASS), timeout), run, events);
            Result notYet = engine.run(withPolicies(leaf("later", PASS), pending), run, events);

            assertThat(failed.status()).isEqualTo(Status.FAILED);
            assertThat(failed.failure()).hasMessage("too slow");
            assertThat(notYet.status()).isEqualTo(Status.PENDING);
            assertThat(notYet.failure()).isInstanceOf(PendingException.class);
        }

        @Test
        void policiesRunOutermostFirstInTheParentsLifetime() {
            List<String> order = Collections.synchronizedList(new ArrayList<>());
            Middleware outer = execution -> {
                order.add("outer in " + ((TestLifetime) execution.lifetime()).scope());
                execution.proceed();
            };
            Middleware inner = execution -> {
                order.add("inner in " + ((TestLifetime) execution.lifetime()).scope());
                execution.proceed();
            };

            engine.run(container("feature", "feature", 1, OnChildFailure.CONTINUE,
                    new Leaf(descriptor("step", "step"), policies(outer, inner), List.of(), List.of(), PASS)),
                    run, events);

            assertThat(order).containsExactly("outer in feature", "inner in feature");
        }
    }

    @Nested
    class Arounds {

        @Test
        void aroundsRunOutermostFirstInsideTheAttemptsLifetime() {
            List<String> order = Collections.synchronizedList(new ArrayList<>());
            Middleware outer = execution -> {
                order.add("outer in " + ((TestLifetime) execution.lifetime()).scope());
                execution.proceed();
            };
            Middleware inner = execution -> {
                order.add("inner in " + ((TestLifetime) execution.lifetime()).scope());
                execution.proceed();
            };

            engine.run(new Leaf(descriptor("step", "step"), List.of(), named(outer, inner), List.of(),
                    lifetime -> order.add("action")), run, events);

            assertThat(order).containsExactly("outer in step", "inner in step", "action");
        }

        @Test
        void eachAroundIsPublishedInsideTheAttemptWithItsOwnOutcome() {
            Middleware passing = Execution::proceed;
            Middleware failingAfter = execution -> {
                execution.proceed();
                throw new IllegalStateException("after hook");
            };

            engine.run(withArounds(leaf("step", PASS), passing, failingAfter), run, events);

            assertThat(events.lines()).containsExactly("started step#1",
                    "around around 1 started step#1", "around around 2 started step#1",
                    "around around 2 finished step#1 FAILED", "around around 1 finished step#1 FAILED",
                    "finished step#1 FAILED", "completed step FAILED x1");
        }

        @Test
        void anAroundSeesWhatEndedWhatItWrapped() {
            IllegalStateException boom = new IllegalStateException("boom");
            PendingException pending = new PendingException("later");
            List<@Nullable Object> seen = Collections.synchronizedList(new ArrayList<>());
            Middleware watching = execution -> {
                seen.add(execution.failure());
                try {
                    execution.proceed();
                } finally {
                    seen.add(execution.status());
                    seen.add(execution.failure());
                }
            };

            engine.run(withArounds(leaf("passing", PASS), watching), run, events);
            engine.run(withArounds(leaf("failing", lifetime -> {
                throw boom;
            }), watching), run, events);
            engine.run(withArounds(leaf("pending", lifetime -> {
                throw pending;
            }), watching), run, events);

            assertThat(seen).containsExactly(null, Status.PASSED, null, null, Status.FAILED, boom,
                    null, Status.PENDING, pending);
        }

        @Test
        void anAroundFinishingTellsWhatItWrappedSoItsOwnFailureIsToldFromWhatPassedThrough() {
            IllegalStateException boom = new IllegalStateException("boom");
            Middleware stopping = execution -> {
                throw new IllegalStateException("before hook");
            };
            Middleware passingThrough = Execution::proceed;

            engine.run(withArounds(leaf("stopped", PASS), stopping), run, events);
            engine.run(withArounds(leaf("failing", lifetime -> {
                throw boom;
            }), passingThrough), run, events);

            List<AroundFinished> finished = events.events().stream()
                    .filter(AroundFinished.class::isInstance).map(AroundFinished.class::cast).toList();
            assertThat(finished).hasSize(2);
            assertThat(finished.get(0).wrapped()).as("an around that did not proceed wrapped nothing").isNull();
            Result wrapped = Objects.requireNonNull(finished.get(1).wrapped());
            assertThat(wrapped.status()).isEqualTo(Status.FAILED);
            assertThat(wrapped.failure()).isSameAs(boom).isSameAs(finished.get(1).result().failure());
            assertThat(wrapped.duration()).isLessThanOrEqualTo(finished.get(1).result().duration());
        }

        @Test
        void lifetimePublisherAttributesPublicationsToTheActiveAroundIndexAndStepBody() {
            Middleware afterStep = execution -> {
                execution.proceed();
                execution.lifetime().findInstance(Publisher.class).orElseThrow()
                        .publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("after")));
            };
            Middleware beforeStep = execution -> {
                execution.lifetime().findInstance(Publisher.class).orElseThrow()
                        .publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("before")));
                execution.proceed();
            };
            Leaf step = new Leaf(descriptor("step", null), List.of(),
                    List.of(new Around("after", Around.Kind.AROUND, Around.Phase.AFTER, "after()", afterStep),
                            new Around("before", Around.Kind.AROUND, Around.Phase.BEFORE, "before()", beforeStep)),
                    List.of(), lifetime -> lifetime.findInstance(Publisher.class).orElseThrow()
                            .publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("body"))));
            Container scenario = container("scenario", "scenario", 1, OnChildFailure.STOP, step);

            engine.run(scenario, run, events);

            List<Published> published = events.events().stream()
                    .filter(Published.class::isInstance).map(Published.class::cast).toList();
            assertThat(published).extracting(p -> p.node().descriptor().id(), Published::around,
                            p -> ((Content.Text) Objects.requireNonNull(p.content()).body()).value())
                    .containsExactly(
                            tuple("step", 1, "before"),
                            tuple("step", -1, "body"),
                            tuple("step", 0, "after"));
        }

        @Test
        void anAroundNotProceedingPassesWhileItsNodeIsSkipped() {
            Middleware stopping = execution -> { };

            engine.run(withArounds(leaf("step", PASS), stopping), run, events);

            assertThat(events.lines()).containsExactly("started step#1",
                    "around around 1 started step#1", "around around 1 finished step#1 PASSED",
                    "finished step#1 SKIPPED", "completed step SKIPPED x1");
        }

        @Test
        void proceedingTwiceFailsTheAttempt() {
            Middleware twice = execution -> {
                execution.proceed();
                execution.proceed();
            };

            Result result = engine.run(withArounds(leaf("step", PASS), twice), run, events);

            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure()).isInstanceOf(IllegalStateException.class).hasMessageContaining("twice");
        }

        @Test
        void returningWithoutProceedingSkipsTheAttemptAndTheChildren() {
            Middleware never = execution -> { };

            Result result = engine.run(withArounds(container("scenario", "scenario", 1, OnChildFailure.STOP,
                    leaf("step", PASS)), never), run, events);

            assertThat(result.status()).isEqualTo(Status.SKIPPED);
            assertThat(events.lines()).containsExactly("started scenario#1",
                    "around around 1 started scenario#1", "around around 1 finished scenario#1 PASSED",
                    "completed step SKIPPED x0",
                    "finished scenario#1 SKIPPED", "completed scenario SKIPPED x1");
            assertThat(run.log()).as("the attempt still opened and closed its lifetime")
                    .containsExactly("open scenario", "close scenario");
        }
    }

    @Nested
    class Publishing {

        @Test
        void whatAMiddlewarePublishesBelongsToTheAttemptRunningThen() {
            AtomicInteger calls = new AtomicInteger();
            Middleware retry = execution -> {
                try {
                    execution.proceed();
                } catch (AssertionError first) {
                    execution.publish("com.acme.retry", Map.of("after", new Value.Text("flaky")), null);
                    execution.proceed();
                }
            };
            Middleware logging = execution -> {
                execution.proceed();
                execution.publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("done")));
            };
            Action flaky = lifetime -> {
                if (calls.incrementAndGet() == 1) {
                    throw new AssertionError("flaky");
                }
            };

            engine.run(withArounds(withPolicies(leaf("step", flaky), retry), logging), run, events);

            assertThat(events.lines()).containsExactly("started step#1",
                    "around around 1 started step#1", "around around 1 finished step#1 FAILED",
                    "finished step#1 FAILED", "published step#1 com.acme.retry",
                    "started step#2", "around around 1 started step#2", "published step#2 pickleflow.log",
                    "around around 1 finished step#2 PASSED", "finished step#2 PASSED", "completed step PASSED x2");
            Published log = events.events().stream().filter(Published.class::isInstance).map(Published.class::cast)
                    .filter(told -> told.type().equals(Published.LOG)).findFirst().orElseThrow();
            assertThat(log.content()).isEqualTo(new Content("text/plain", new Content.Text("done")));
        }

        @Test
        void glueGetsAPublisherFromItsLifetimeTellingOfTheStepRunningOnItsThreadElseOfTheScenario() {
            AtomicReference<@Nullable Publisher> kept = new AtomicReference<>();
            Action shooting = lifetime -> {
                Publisher publisher = lifetime.getInstance(Publisher.class);
                kept.set(publisher);
                publisher.publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text("on step")));
                Thread other = Thread.ofVirtual().start(() -> publisher.publish("com.acme.background", Map.of(), null));
                other.join();
            };
            Middleware configuring = execution -> {
                execution.lifetime().getInstance(Publisher.class).publish("com.acme.setup", Map.of(), null);
                execution.proceed();
            };

            engine.run(withArounds(container("scenario", "scenario", 1, OnChildFailure.STOP,
                    leaf("step", shooting)), configuring), run, events);

            assertThat(events.lines()).containsExactly("started scenario#1",
                    "around around 1 started scenario#1", "published scenario#1 com.acme.setup",
                    "started step#1", "published step#1 pickleflow.log", "published scenario#1 com.acme.background",
                    "finished step#1 PASSED", "completed step PASSED x1",
                    "around around 1 finished scenario#1 PASSED", "finished scenario#1 PASSED",
                    "completed scenario PASSED x1");
            assertThatThrownBy(() -> Objects.requireNonNull(kept.get()).publish("com.acme.late", Map.of(), null))
                    .as("the scenario's attempt is over").isInstanceOf(IllegalStateException.class);
        }

        @Test
        void aLifetimeHoldsTheDescriptorOfItsNodeWhichAStepAroundGetsItsScenarioFrom() {
            List<String> seen = new ArrayList<>();
            Middleware stepAround = execution -> {
                seen.add(execution.node().descriptor().id() + " in "
                        + execution.lifetime().getInstance(Descriptor.class).id());
                execution.proceed();
            };
            Leaf step = leaf("step", lifetime -> { });
            Leaf wrapped = new Leaf(step.descriptor(), step.policies(),
                    List.of(new Around("each step", Around.Kind.AROUND, stepAround)), step.constraints(), step.action());

            engine.run(container("scenario", "scenario", 1, OnChildFailure.STOP, wrapped), run, events);

            assertThat(seen).containsExactly("step in scenario");
        }

        @Test
        void aLifetimeAConfigurerReplacesItWithGetsAPublisherToo() {
            TestLifetime replacement = TestLifetime.root();
            Middleware replacing = execution -> execution.proceed(replacement);
            Action step = lifetime -> lifetime.getInstance(Publisher.class).publish("com.acme.step", Map.of(), null);

            engine.run(withArounds(container("scenario", "scenario", 1, OnChildFailure.STOP, leaf("step", step)),
                    replacing), run, events);

            assertThat(events.lines()).contains("published step#1 com.acme.step");
            assertThat(replacement.findInstance(Publisher.class)).isPresent();
            assertThat(replacement.findInstance(Descriptor.class)).map(Descriptor::id).contains("scenario");
        }

        @Test
        void nothingIsPublishedOnceWhatTheExecutionWrapsIsOver() {
            AtomicReference<@Nullable Execution> around = new AtomicReference<>();
            AtomicReference<@Nullable Execution> policy = new AtomicReference<>();
            Middleware keepingAround = execution -> {
                around.set(execution);
                execution.proceed();
            };
            Middleware keepingPolicy = execution -> {
                policy.set(execution);
                execution.proceed();
                execution.publish("com.acme.after", Map.of(), null);
            };

            engine.run(withArounds(withPolicies(leaf("step", PASS), keepingPolicy), keepingAround), run, events);

            assertThat(events.lines()).contains("published step#1 com.acme.after");
            assertThatThrownBy(() -> Objects.requireNonNull(around.get()).publish("com.acme.late", Map.of(), null))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("'step'");
            assertThatThrownBy(() -> Objects.requireNonNull(policy.get()).publish("com.acme.late", Map.of(), null))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> Objects.requireNonNull(policy.get()).publish(" ", Map.of(), null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Failures {

        @Test
        void failuresAndPendingStepsEndTheirNodeAndNothingElse() {
            Result result = engine.run(container("feature", null, 1, OnChildFailure.CONTINUE,
                    leaf("assertion", fail("expected 90")), leaf("pending", lifetime -> {
                        throw new PendingException();
                    }), leaf("passing", PASS)), run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("assertion").result().failure()).isInstanceOf(AssertionError.class);
            assertThat(events.completed("pending").result().status()).isEqualTo(Status.PENDING);
            assertThat(events.completed("passing").result().status()).isEqualTo(Status.PASSED);
        }

        @Test
        void aLifetimeFailingToCloseFailsAPassingAttemptAndIsSuppressedInAFailingOne() {
            run.failClosing("step");

            Result passing = engine.run(leaf("passing", "step", PASS), run, events);
            Result failing = engine.run(leaf("failing", "step", fail("first")), run, events);

            assertThat(passing.status()).isEqualTo(Status.FAILED);
            assertThat(passing.failure()).hasMessage("closing step");
            assertThat(failing.status()).isEqualTo(Status.FAILED);
            assertThat(failing.failure()).hasMessage("first");
            assertThat(failing.failure().getSuppressed()).extracting(Throwable::getMessage)
                    .containsExactly("closing step");
        }

        @Test
        void aFailingListenerChangesNothing() {
            EventListener failing = event -> {
                events.on(event);
                throw new IllegalStateException("listener");
            };

            Result result = engine.run(container("scenario", null, 1, OnChildFailure.STOP, leaf("step", PASS)),
                    run, failing);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.lines()).hasSize(6);
        }

        @Test
        void aFailureEscapingAParallelChildFailsItVisibly() {
            AtomicInteger callsOnB = new AtomicInteger();
            AtomicBoolean thrown = new AtomicBoolean();
            Clock failingOnce = new Clock() {
                @Override
                public ZoneOffset getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    // b's thread stamps Started, Finished, then Completed: failing there is past the node's handling
                    if (Thread.currentThread().getName().equals("pickleflow-b") && callsOnB.incrementAndGet() == 3
                            && thrown.compareAndSet(false, true)) {
                        throw new IllegalStateException("clock");
                    }
                    return CLOCK.instant();
                }
            };
            DefaultEngine failing = new DefaultEngine(4, failingOnce);

            Result result = failing.run(container("scenario", null, 2, OnChildFailure.STOP, leaf("a", PASS),
                    leaf("b", PASS)), run, events);

            assertThat(thrown).isTrue();
            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure()).hasMessage("clock");
            assertThat(events.completed("b").result().status()).isEqualTo(Status.FAILED);
        }

        @Test
        void virtualMachineErrorsPropagate() {
            assertThatThrownBy(() -> engine.run(leaf("step", lifetime -> {
                throw new StackOverflowError("deep");
            }), run, events)).isInstanceOf(StackOverflowError.class);
        }
    }

    @Nested
    class Children {

        @Test
        void stopSkipsTheRemainingChildrenAndFailsTheContainerWithTheFailure() {
            AtomicReference<@Nullable Throwable> seenByAround = new AtomicReference<>();
            Middleware around = execution -> {
                try {
                    execution.proceed();
                } catch (Throwable e) {
                    seenByAround.set(e);
                    throw e;
                }
            };

            Result result = engine.run(withArounds(container("scenario", null, 1, OnChildFailure.STOP,
                    leaf("first", fail("broken")), leaf("second", PASS), leaf("third", PASS)), around), run, events);

            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure()).hasMessage("broken").isSameAs(seenByAround.get());
            assertThat(events.lines()).contains("completed second SKIPPED x0", "completed third SKIPPED x0")
                    .doesNotContain("started second#1", "started third#1");
        }

        @Test
        void stopWithAPendingChildEndsTheContainerPending() {
            Result result = engine.run(container("scenario", null, 1, OnChildFailure.STOP,
                    leaf("first", lifetime -> {
                        throw new PendingException();
                    }), leaf("second", PASS)), run, events);

            assertThat(result.status()).isEqualTo(Status.PENDING);
            assertThat(events.completed("second").result().status()).isEqualTo(Status.SKIPPED);
        }

        @Test
        void whatAClassifierTellsSkippedStopsTheContainerSkippedWithWhatWasThrown() {
            IllegalStateException assumption = new IllegalStateException("not on sundays");
            DefaultEngine classifying = new DefaultEngine(4, CLOCK,
                    List.of(failure -> "not on sundays".equals(failure.getMessage()) ? Status.SKIPPED : null));

            Result result = classifying.run(container("scenario", null, 1, OnChildFailure.STOP,
                    leaf("first", lifetime -> {
                        throw assumption;
                    }), leaf("second", PASS)), run, events);

            assertThat(result.status()).isEqualTo(Status.SKIPPED);
            assertThat(result.failure()).isSameAs(assumption);
            assertThat(events.completed("first").result().status()).isEqualTo(Status.SKIPPED);
            assertThat(events.completed("first").result().failure()).isSameAs(assumption);
            assertThat(events.completed("second").result().status()).isEqualTo(Status.SKIPPED);
            assertThat(events.completed("second").result().failure()).isNull();
        }

        @Test
        void aSkipAClassifierTellsSkipsAloneEndsOnlyItsNodeAndTheContainerRunsOnAndPasses() {
            IllegalStateException guard = new IllegalStateException("guard");
            FailureClassifier alone = new FailureClassifier() {
                @Override
                public @Nullable Status classify(Throwable failure) {
                    return "guard".equals(failure.getMessage()) ? Status.SKIPPED : null;
                }

                @Override
                public boolean skipsAlone(Throwable failure) {
                    return "guard".equals(failure.getMessage());
                }
            };
            DefaultEngine classifying = new DefaultEngine(4, CLOCK, List.of(alone));

            Result result = classifying.run(container("scenario", null, 1, OnChildFailure.STOP,
                    leaf("first", lifetime -> {
                        throw guard;
                    }), leaf("second", PASS)), run, events);
            Result failed = classifying.run(container("failing", null, 1, OnChildFailure.STOP,
                    leaf("skipped", lifetime -> {
                        throw guard;
                    }), leaf("broken", fail("broken")), leaf("after", PASS)), run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(result.failure()).isNull();
            assertThat(events.completed("first").result().status()).isEqualTo(Status.SKIPPED);
            assertThat(events.completed("first").result().failure()).isSameAs(guard);
            assertThat(events.completed("second").result().status()).isEqualTo(Status.PASSED);
            assertThat(failed.status()).isEqualTo(Status.FAILED);
            assertThat(events.completed("after").result().status()).isEqualTo(Status.SKIPPED);
        }

        @Test
        void aClassifierThatFailsTellingIfASkipIsAloneLeavesItStopping() {
            IllegalStateException guard = new IllegalStateException("guard");
            FailureClassifier broken = new FailureClassifier() {
                @Override
                public @Nullable Status classify(Throwable failure) {
                    return Status.SKIPPED;
                }

                @Override
                public boolean skipsAlone(Throwable failure) {
                    throw new IllegalStateException("classifier");
                }
            };
            DefaultEngine classifying = new DefaultEngine(4, CLOCK, List.of(broken));

            Result result = classifying.run(container("scenario", null, 1, OnChildFailure.STOP,
                    leaf("first", lifetime -> {
                        throw guard;
                    }), leaf("second", PASS)), run, events);

            assertThat(result.status()).isEqualTo(Status.SKIPPED);
            assertThat(result.failure()).isSameAs(guard);
            assertThat(events.completed("first").result().status()).isEqualTo(Status.SKIPPED);
            assertThat(events.completed("second").result().status()).isEqualTo(Status.SKIPPED);
        }

        @Test
        void whatAClassifierTellsPendingEndsPendingAsThrownAndAFailureStillWinsOverIt() {
            IllegalStateException later = new IllegalStateException("later");
            DefaultEngine classifying = new DefaultEngine(4, CLOCK,
                    List.of(failure -> "later".equals(failure.getMessage()) ? Status.PENDING : null));

            Result pending = classifying.run(withArounds(leaf("step", lifetime -> {
                throw later;
            }), Execution::proceed), run, events);
            Result failed = classifying.run(container("scenario", null, 1, OnChildFailure.CONTINUE,
                    leaf("pending", lifetime -> {
                        throw later;
                    }), leaf("failing", fail("broken"))), run, events);

            assertThat(pending.status()).isEqualTo(Status.PENDING);
            assertThat(pending.failure()).isSameAs(later);
            assertThat(events.events()).filteredOn(AroundFinished.class::isInstance).map(AroundFinished.class::cast)
                    .extracting(finished -> finished.result().status()).containsExactly(Status.PENDING);
            assertThat(failed.status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("failing").result().status()).isEqualTo(Status.FAILED);
        }

        @Test
        void theFirstClassifierToAnswerIsTakenAndOneThatThrowsLeavesTheFailureFailed() {
            IllegalStateException thrown = new IllegalStateException("thrown");
            IllegalStateException classifierBroke = new IllegalStateException("classifier");
            DefaultEngine answering = new DefaultEngine(4, CLOCK,
                    List.of(failure -> null, failure -> Status.PASSED, failure -> Status.SKIPPED));
            DefaultEngine broken = new DefaultEngine(4, CLOCK, List.of(failure -> {
                throw classifierBroke;
            }, failure -> Status.SKIPPED));

            Result asFailed = answering.run(leaf("passed-is-failed", lifetime -> {
                throw new IllegalStateException("passed is no answer for a failure");
            }), run, events);
            Result unclassified = broken.run(leaf("broken", lifetime -> {
                throw thrown;
            }), run, events);

            assertThat(asFailed.status()).isEqualTo(Status.FAILED);
            assertThat(unclassified.status()).isEqualTo(Status.FAILED);
            assertThat(thrown.getSuppressed()).containsExactly(classifierBroke);
        }

        @Test
        void aPendingExceptionIsPendingWhatEverTheClassifiersSay() {
            DefaultEngine failing = new DefaultEngine(4, CLOCK, List.of(failure -> Status.FAILED));

            Result result = failing.run(leaf("step", lifetime -> {
                throw new PendingException();
            }), run, events);

            assertThat(result.status()).isEqualTo(Status.PENDING);
        }

        @Test
        void continueRunsEveryChildAndTheContainerPasses() {
            Result result = engine.run(container("feature", null, 1, OnChildFailure.CONTINUE,
                    leaf("first", fail("broken")), leaf("second", PASS)), run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("second").result().status()).isEqualTo(Status.PASSED);
        }

        @Test
        void stopWithParallelChildrenLetsRunningOnesFinishAndSuppressesTheirFailures() {
            CountDownLatch secondStarted = new CountDownLatch(1);
            CountDownLatch unstartedSkipped = new CountDownLatch(1);
            EventListener listener = event -> {
                events.on(event);
                String id = event.node().descriptor().id();
                if (event instanceof Started && id.equals("second")) {
                    secondStarted.countDown();
                }
                if (event instanceof Completed && id.equals("third")) {
                    unstartedSkipped.countDown();
                }
            };
            Action failOnceBothRun = lifetime -> {
                assertThat(secondStarted.await(10, TimeUnit.SECONDS)).isTrue();
                throw new AssertionError("first");
            };
            Action failOnceThirdSkipped = lifetime -> {
                assertThat(unstartedSkipped.await(10, TimeUnit.SECONDS)).isTrue();
                throw new AssertionError("later");
            };

            Result result = engine.run(container("scenario", null, 2, OnChildFailure.STOP,
                    leaf("first", failOnceBothRun), leaf("second", failOnceThirdSkipped), leaf("third", PASS)), run,
                    listener);

            assertThat(result.status()).isEqualTo(Status.FAILED);
            assertThat(result.failure()).hasMessage("first");
            assertThat(result.failure().getSuppressed()).extracting(Throwable::getMessage).containsExactly("later");
            assertThat(events.completed("second").result().status()).as("a running child finishes")
                    .isEqualTo(Status.FAILED);
            assertThat(events.starts("third")).isZero();
        }

        @Test
        void parallelismBoundsHowManyChildrenRunAtOnce() {
            Concurrency concurrency = new Concurrency();
            CyclicBarrier pairs = new CyclicBarrier(2);
            Action step = lifetime -> concurrency.during(() -> pairs.await(10, TimeUnit.SECONDS));

            Result result = engine.run(container("feature", null, 2, OnChildFailure.CONTINUE,
                    leaf("a", step), leaf("b", step), leaf("c", step), leaf("d", step)), run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(concurrency.max()).as("two met at each barrier, never more at once").isEqualTo(2);
        }

        @Test
        void parallelismZeroUsesTheEnginesDefault() {
            Concurrency concurrency = new Concurrency();
            CyclicBarrier all = new CyclicBarrier(4);
            Action step = lifetime -> concurrency.during(() -> all.await(10, TimeUnit.SECONDS));
            Node[] steps = new Node[8];
            for (int i = 0; i < steps.length; i++) {
                steps[i] = leaf("s" + i, step);
            }

            engine.run(container("feature", null, 0, OnChildFailure.CONTINUE, steps), run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
            assertThat(concurrency.max()).isEqualTo(4);
        }
    }

    @Nested
    class Constraints {

        @Test
        void writersOfAResourceRunAlone() {
            Concurrency concurrency = new Concurrency();
            Action step = lifetime -> concurrency.during(() -> Thread.sleep(Duration.ofMillis(20)));
            Lock write = new Lock("db", Lock.Access.WRITE);

            engine.run(container("feature", null, 4, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), write), constrained(leaf("b", step), write),
                    constrained(leaf("c", step), write)), run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
            assertThat(concurrency.max()).isEqualTo(1);
        }

        @Test
        void readersOfAResourceRunSideBySide() {
            CyclicBarrier together = new CyclicBarrier(2);
            Action step = lifetime -> together.await(10, TimeUnit.SECONDS);
            Lock read = new Lock("db", Lock.Access.READ);

            engine.run(container("feature", null, 4, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), read), constrained(leaf("b", step), read)), run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
        }

        @Test
        void aPoolLetsAsManyRunAsItHasPermits() {
            Concurrency concurrency = new Concurrency();
            CyclicBarrier pairs = new CyclicBarrier(2);
            Action step = lifetime -> concurrency.during(() -> pairs.await(10, TimeUnit.SECONDS));
            Permit browser = new Permit("browsers", 2);

            engine.run(container("feature", null, 4, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), browser), constrained(leaf("b", step), browser),
                    constrained(leaf("c", step), browser), constrained(leaf("d", step), browser)), run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
            assertThat(concurrency.max()).isEqualTo(2);
        }

        @Test
        void aNodesDurationLeavesOutWaitingForItsConstraints() {
            Action step = lifetime -> Thread.sleep(Duration.ofMillis(300));
            Lock write = new Lock("db", Lock.Access.WRITE);

            engine.run(container("feature", null, 4, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), write), constrained(leaf("b", step), write)), run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
            assertThat(List.of(events.completed("a"), events.completed("b")))
                    .as("the second waited 300ms for the lock, which is not its time")
                    .allSatisfy(completed -> assertThat(completed.result().duration())
                            .isBetween(Duration.ofMillis(300), Duration.ofMillis(550)));
        }

        @Test
        void aNodeTakesItsDescendantsConstraintsAndTheyRunOneAfterAnother() {
            Concurrency concurrency = new Concurrency();
            Action step = lifetime -> concurrency.during(() -> Thread.sleep(Duration.ofMillis(20)));
            Node feature = constrained(container("feature", null, 4, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), new Lock("db", Lock.Access.WRITE)), leaf("b", step),
                    leaf("c", step)), new Lock("db", Lock.Access.READ), new Permit("browsers", 1));

            engine.run(feature, run, events);

            assertThat(events.statuses()).containsOnly(Status.PASSED);
            assertThat(concurrency.max()).isEqualTo(1);
            assertThat(ConstraintPool.subtree(feature)).containsExactly(new Lock("db", Lock.Access.WRITE),
                    new Permit("browsers", 1));
        }

        @Test
        void aNodeHoldingOnlyReadLocksLetsItsSubtreeRunSideBySide() {
            CyclicBarrier together = new CyclicBarrier(3);
            Action step = lifetime -> together.await(10, TimeUnit.SECONDS);
            Lock read = new Lock("db", Lock.Access.READ);
            Node feature = constrained(container("feature", null, 4, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), read),
                    container("rule", null, 2, OnChildFailure.CONTINUE, leaf("b", step), leaf("c", step))), read);

            Result result = engine.run(feature, run, events);

            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.statuses()).as("all three met at the barrier, so they ran at once")
                    .containsOnly(Status.PASSED);
        }

        @Test
        void aWriterWaitsForAReadingSubtreeWithoutDeadlockingIt() {
            AtomicInteger readers = new AtomicInteger();
            AtomicInteger writers = new AtomicInteger();
            List<String> overlaps = Collections.synchronizedList(new ArrayList<>());
            Lock read = new Lock("db", Lock.Access.READ);
            Lock write = new Lock("db", Lock.Access.WRITE);
            Action reading = lifetime -> {
                readers.incrementAndGet();
                try {
                    Thread.sleep(Duration.ofMillis(30));
                    if (writers.get() > 0) {
                        overlaps.add("reader saw a writer");
                    }
                } finally {
                    readers.decrementAndGet();
                }
            };
            Action writing = lifetime -> {
                writers.incrementAndGet();
                try {
                    if (readers.get() > 0) {
                        overlaps.add("writer saw a reader");
                    }
                    Thread.sleep(Duration.ofMillis(10));
                } finally {
                    writers.decrementAndGet();
                }
            };

            for (int round = 0; round < 10; round++) {
                // the children declare the lock their feature holds: they must not queue for it behind the writer
                Node feature = constrained(container("feature", null, 2, OnChildFailure.CONTINUE,
                        constrained(leaf("a", reading), read), constrained(leaf("b", reading), read)), read);
                Result result = engine.run(container("run" + round, null, 2, OnChildFailure.CONTINUE, feature,
                        constrained(leaf("writer", writing), write)), run, new Recorder());
                assertThat(result.status()).isEqualTo(Status.PASSED);
            }
            assertThat(overlaps).isEmpty();
        }

        @Test
        void constraintsNestedInOppositeOrdersDoNotDeadlock() {
            Action step = lifetime -> Thread.sleep(Duration.ofMillis(10));
            Node x = constrained(container("x", null, 1, OnChildFailure.CONTINUE,
                    constrained(leaf("x-step", step), new Permit("pool", 1))), new Lock("a", Lock.Access.WRITE));
            Node y = constrained(container("y", null, 1, OnChildFailure.CONTINUE,
                    constrained(leaf("y-step", step), new Lock("a", Lock.Access.WRITE))), new Permit("pool", 1));

            for (int round = 0; round < 20; round++) {
                Result result = engine.run(container("run" + round, null, 2, OnChildFailure.CONTINUE, x, y), run,
                        new Recorder());
                assertThat(result.status()).isEqualTo(Status.PASSED);
            }
        }

        @Test
        void completedIsPublishedBeforeTheConstraintsAreReleased() {
            Lock write = new Lock("db", Lock.Access.WRITE);
            List<String> order = Collections.synchronizedList(new ArrayList<>());
            EventListener listener = event -> {
                if (event instanceof Completed completed && completed.node() instanceof Leaf) {
                    order.add("completed " + completed.node().descriptor().id());
                }
            };
            Action step = lifetime -> order.add("ran");

            engine.run(container("feature", null, 2, OnChildFailure.CONTINUE,
                    constrained(leaf("a", step), write), constrained(leaf("b", step), write)), run, listener);

            assertThat(order).hasSize(4);
            assertThat(order.get(0)).isEqualTo("ran");
            assertThat(order.get(1)).as("the first writer completed before the second ran").startsWith("completed");
            assertThat(order.get(2)).isEqualTo("ran");
            assertThat(order.get(3)).startsWith("completed");
        }
    }

    @Nested
    class Checks {

        @Test
        void nodeIdsMustBeUnique() {
            assertThatThrownBy(() -> engine.run(container("feature", null, 1, OnChildFailure.CONTINUE,
                    leaf("same", PASS), leaf("same", PASS)), run, events))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("same");
            assertThat(events.lines()).isEmpty();
        }

        @Test
        void thePermitsOfAPoolMustAgreeOnItsSize() {
            assertThatThrownBy(() -> engine.run(container("feature", null, 1, OnChildFailure.CONTINUE,
                    constrained(leaf("a", PASS), new Permit("browsers", 2)),
                    constrained(leaf("b", PASS), new Permit("browsers", 3))), run, events))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("browsers");
            assertThat(events.lines()).isEmpty();
        }

        @Test
        void theDefaultParallelismMustBePositive() {
            assertThatThrownBy(() -> new DefaultEngine(0, CLOCK))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Interruption {

        @Test
        void interruptingTheCallerSkipsWhatHasNotStartedAndKeepsTheFlag() {
            Result result = engine.run(container("scenario", null, 1, OnChildFailure.STOP,
                    leaf("interrupting", lifetime -> Thread.currentThread().interrupt()), leaf("next", PASS)),
                    run, events);

            assertThat(Thread.interrupted()).as("the flag is set again, and cleared here").isTrue();
            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events.lines()).contains("completed interrupting PASSED x1", "completed next SKIPPED x0")
                    .doesNotContain("started next#1");
        }

        @Test
        void interruptingAWaitingCallerLetsRunningChildrenFinish() throws InterruptedException {
            CountDownLatch bothStarted = new CountDownLatch(2);
            CountDownLatch release = new CountDownLatch(1);
            EventListener listener = event -> {
                events.on(event);
                if (event instanceof Started started && started.node() instanceof Leaf) {
                    bothStarted.countDown();
                }
            };
            Action waiting = lifetime -> assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            AtomicReference<@Nullable Result> result = new AtomicReference<>();
            AtomicReference<@Nullable Boolean> flagAfter = new AtomicReference<>();
            Thread caller = Thread.ofPlatform().start(() -> {
                result.set(engine.run(container("feature", null, 2, OnChildFailure.CONTINUE,
                        leaf("a", waiting), leaf("b", waiting), leaf("c", PASS)), run, listener));
                flagAfter.set(Thread.currentThread().isInterrupted());
            });

            assertThat(bothStarted.await(10, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            release.countDown();
            caller.join();

            assertThat(flagAfter.get()).isTrue();
            assertThat(events.completed("a").result().status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("b").result().status()).isEqualTo(Status.PASSED);
            assertThat(events.starts("c")).isZero();
            assertThat(events.completed("c").result().status()).isEqualTo(Status.SKIPPED);
            assertThat(result.get()).isNotNull();
        }

        @Test
        void interruptingTheCallerStopsAChildWaitingForALock() throws InterruptedException {
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Lock write = new Lock("db", Lock.Access.WRITE);
            Action hold = lifetime -> {
                holding.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            };
            CountDownLatch waiterDone = new CountDownLatch(1);
            EventListener listener = event -> {
                events.on(event);
                if (event instanceof Completed completed && completed.node().descriptor().id().equals("waiter")) {
                    waiterDone.countDown();
                }
            };
            AtomicReference<@Nullable Boolean> flagAfter = new AtomicReference<>();
            Thread caller = Thread.ofPlatform().start(() -> {
                // the waiter asks for the lock only once the holder holds it
                Node waiter = withPolicies(container("group", null, 1, OnChildFailure.STOP,
                        constrained(leaf("waiter", PASS), write)), execution -> {
                            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
                            execution.proceed();
                        });
                engine.run(container("feature", null, 4, OnChildFailure.CONTINUE,
                        constrained(leaf("holder", hold), write), waiter), run, listener);
                flagAfter.set(Thread.currentThread().isInterrupted());
            });

            assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(Duration.ofMillis(100)); // the waiter, on its own thread, now waits for the lock
            caller.interrupt();
            assertThat(waiterDone.await(10, TimeUnit.SECONDS)).as("the waiter stopped waiting").isTrue();
            release.countDown();
            caller.join();

            assertThat(flagAfter.get()).isTrue();
            assertThat(events.completed("holder").result().status()).isEqualTo(Status.PASSED);
            assertThat(events.starts("waiter")).isZero();
            assertThat(events.completed("waiter").result().status()).isEqualTo(Status.SKIPPED);
        }

        @Test
        void aCancelledRetryPreservesTheLastFailureStatusInsteadOfPassing() {
            CountDownLatch firstAttemptDone = new CountDownLatch(1);
            AtomicReference<Thread> callerThread = new AtomicReference<>();
            Middleware retry = execution -> {
                try {
                    execution.proceed();
                } catch (AssertionError failure) {
                    callerThread.get().interrupt();
                    execution.proceed();
                }
            };
            Leaf flaky = leaf("flaky", lifetime -> {
                firstAttemptDone.countDown();
                throw new AssertionError("boom");
            });

            try {
                callerThread.set(Thread.currentThread());
                Result result = engine.run(withPolicies(flaky, retry), run, events);

                assertThat(firstAttemptDone.getCount()).isZero();
                assertThat(result.status()).isEqualTo(Status.FAILED);
                assertThat(result.failure()).isInstanceOf(AssertionError.class).hasMessage("boom");
                assertThat(events.completed("flaky").result().status()).isEqualTo(Status.FAILED);
            } finally {
                Thread.interrupted(); // clear interrupt flag set by EngineRun when returning
            }
        }

        @Test
        void interruptingAWorkerThreadDoesNotCancelTheRun() throws InterruptedException {
            Constraint write = new Lock("db", Lock.Access.WRITE);
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch releaseHolder = new CountDownLatch(1);
            CountDownLatch waiterProceeding = new CountDownLatch(1);
            CountDownLatch waiterCompleted = new CountDownLatch(1);
            CountDownLatch releaseWaiter = new CountDownLatch(1);
            AtomicReference<@Nullable Thread> waiterThread = new AtomicReference<>();

            Leaf holder = leaf("holder", lifetime -> {
                holding.countDown();
                releaseHolder.await();
            });
            Leaf waiter = leaf("waiter", lifetime -> { });
            Node guardedWaiter = withPolicies(
                    container("waiter-group", null, 1, OnChildFailure.STOP, constrained(waiter, write)),
                    execution -> {
                        holding.await();
                        waiterThread.set(Thread.currentThread());
                        waiterProceeding.countDown();
                        execution.proceed();
                    });
            Leaf sibling = leaf("sibling", lifetime -> releaseWaiter.await());
            Container root = container("run", null, 4, OnChildFailure.CONTINUE,
                    constrained(holder, write), guardedWaiter, sibling);

            EventListener listener = event -> {
                events.on(event);
                if (event instanceof Completed completed && completed.node().descriptor().id().equals("waiter")) {
                    waiterCompleted.countDown();
                }
            };
            AtomicReference<@Nullable Result> runResult = new AtomicReference<>();
            Thread runner = new Thread(() -> runResult.set(engine.run(root, run, listener)));
            runner.start();

            assertThat(waiterProceeding.await(10, TimeUnit.SECONDS)).isTrue();
            Thread thread = Objects.requireNonNull(waiterThread.get());
            while (thread.getState() == Thread.State.RUNNABLE) {
                Thread.onSpinWait();
            }
            thread.interrupt();
            assertThat(waiterCompleted.await(10, TimeUnit.SECONDS)).isTrue();

            // release sibling and holder; neither caller nor sibling should be cancelled
            releaseWaiter.countDown();
            releaseHolder.countDown();
            runner.join(Duration.ofSeconds(10));

            assertThat(runner.isInterrupted()).isFalse();
            Result actual = Objects.requireNonNull(runResult.get());
            assertThat(actual.status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("holder").result().status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("sibling").result().status()).isEqualTo(Status.PASSED);
            assertThat(events.completed("waiter").result().status()).isEqualTo(Status.SKIPPED);
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Trees, as generated code would build them, and what the run publishes
    // ------------------------------------------------------------------------------------------------

    private static Descriptor descriptor(String id, @Nullable String scope) {
        return new Descriptor(id, Descriptor.Kind.SCENARIO, id, scope, null, Location.UNKNOWN, List.of());
    }

    private static Leaf leaf(String id, Action action) {
        return leaf(id, null, action);
    }

    private static Leaf leaf(String id, @Nullable String scope, Action action) {
        return new Leaf(descriptor(id, scope), List.of(), List.of(), List.of(), action);
    }

    private static Container container(String id, @Nullable String scope, int parallelism, OnChildFailure onFailure,
                                       Node... children) {
        return new Container(descriptor(id, scope), parallelism, onFailure, List.of(), List.of(), List.of(),
                List.of(children));
    }

    private static Node withPolicies(Node node, Middleware... policies) {
        return switch (node) {
            case Leaf leaf -> new Leaf(leaf.descriptor(), policies(policies), leaf.arounds(), leaf.constraints(),
                    leaf.action());
            case Container c -> new Container(c.descriptor(), c.parallelism(), c.onChildFailure(), policies(policies),
                    c.arounds(), c.constraints(), c.children());
        };
    }

    private static List<Policy> policies(Middleware... policies) {
        List<Policy> named = new ArrayList<>();
        for (int i = 0; i < policies.length; i++) {
            named.add(new Policy("policy " + (i + 1), Map.of(), policies[i]));
        }
        return named;
    }

    private static List<Around> named(Middleware... arounds) {
        List<Around> named = new ArrayList<>();
        for (int i = 0; i < arounds.length; i++) {
            named.add(new Around("around " + (i + 1), Around.Kind.AROUND, arounds[i]));
        }
        return named;
    }

    private static Node withArounds(Node node, Middleware... arounds) {
        return switch (node) {
            case Leaf leaf -> new Leaf(leaf.descriptor(), leaf.policies(), named(arounds), leaf.constraints(),
                    leaf.action());
            case Container c -> new Container(c.descriptor(), c.parallelism(), c.onChildFailure(), c.policies(),
                    named(arounds), c.constraints(), c.children());
        };
    }

    private static Node constrained(Node node, Constraint... constraints) {
        return switch (node) {
            case Leaf leaf -> new Leaf(leaf.descriptor(), leaf.policies(), leaf.arounds(), List.of(constraints),
                    leaf.action());
            case Container c -> new Container(c.descriptor(), c.parallelism(), c.onChildFailure(), c.policies(),
                    c.arounds(), List.of(constraints), c.children());
        };
    }

    private static Action fail(String message) {
        return lifetime -> {
            throw new AssertionError(message);
        };
    }

    /** Counts how many run at once. */
    private static final class Concurrency {
        private final AtomicInteger now = new AtomicInteger();
        private final AtomicInteger max = new AtomicInteger();

        void during(Work work) throws Throwable {
            max.accumulateAndGet(now.incrementAndGet(), Math::max);
            try {
                work.run();
            } finally {
                now.decrementAndGet();
            }
        }

        int max() {
            return max.get();
        }
    }

    @FunctionalInterface
    private interface Work {
        void run() throws Throwable;
    }

    /** Records events, thread-safely. */
    private static final class Recorder implements EventListener {
        private final List<Event> events = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void on(Event event) {
            events.add(event);
        }

        List<Event> events() {
            synchronized (events) {
                return List.copyOf(events);
            }
        }

        /**
         * As {@code started id#n}, {@code finished id#n STATUS} and {@code completed id STATUS xN}, the attempts
         * numbered as a listener does: by the node's starts since it last completed.
         */
        List<String> lines() {
            Map<String, Integer> attempts = new HashMap<>();
            List<String> lines = new ArrayList<>();
            for (Event event : events()) {
                String id = id(event);
                lines.add(switch (event) {
                    case Started ignored -> "started " + id + "#" + attempts.merge(id, 1, Integer::sum);
                    case AroundStarted started -> "around " + started.around().name() + " started " + id + "#"
                            + attempts.get(id);
                    case AroundFinished finished -> "around " + finished.around().name() + " finished " + id + "#"
                            + attempts.get(id) + " " + finished.result().status();
                    case Published published -> "published " + id + "#" + attempts.get(id) + " "
                            + published.type();
                    case Finished finished -> "finished " + id + "#" + attempts.get(id) + " "
                            + finished.result().status();
                    case Completed completed -> "completed " + id + " " + completed.result().status() + " x"
                            + Objects.requireNonNullElse(attempts.remove(id), 0);
                });
            }
            return lines;
        }

        /** How many times node {@code id} started. */
        long starts(String id) {
            return events().stream().filter(event -> event instanceof Started && id(event).equals(id)).count();
        }

        Completed completed(String id) {
            return events().stream()
                    .filter(event -> event instanceof Completed && id(event).equals(id))
                    .map(Completed.class::cast)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no Completed for " + id));
        }

        /** The status every node completed with. */
        List<Status> statuses() {
            return events().stream()
                    .filter(Completed.class::isInstance)
                    .map(event -> ((Completed) event).result().status())
                    .toList();
        }

        private static String id(Event event) {
            return event.node().descriptor().id();
        }
    }
}
