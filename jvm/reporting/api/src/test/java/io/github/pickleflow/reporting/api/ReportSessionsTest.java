package io.github.pickleflow.reporting.api;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportSessionsTest {

    @Test
    void sequentialSerializesConcurrentEventsAndClosesIdempotently() throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        List<Event> seen = new ArrayList<>();

        ReportSession session = ReportSessions.sequential(new ReportSession() {
            @Override
            public void on(Event event) {
                int current = active.incrementAndGet();
                maxConcurrent.accumulateAndGet(current, Math::max);
                try {
                    seen.add(event);
                    Thread.sleep(Duration.ofMillis(2));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    active.decrementAndGet();
                }
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        });

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of());
        Completed event = new Completed(run, 1, new Result(Status.PASSED, null, Duration.ZERO), Instant.now());

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            workers.add(Thread.ofVirtual().start(() -> {
                try {
                    start.await();
                    session.on(event);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        start.countDown();
        for (Thread worker : workers) {
            worker.join();
        }

        session.close();
        session.close();

        assertThat(maxConcurrent.get()).isEqualTo(1);
        assertThat(seen).hasSize(threads);
        assertThat(closes.get()).isEqualTo(1);
    }

    @Test
    void onCompleteInvokesConsumerOnceOnCloseAndPropagatesCheckedExceptions() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ReportSession okSession = ReportSessions.onComplete(snapshot -> calls.incrementAndGet());

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of());
        okSession.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(10)), Instant.now()));

        okSession.close();
        okSession.close();
        assertThat(calls.get()).isEqualTo(1);

        ReportSession failingSession = ReportSessions.onComplete(snapshot -> {
            throw new IOException("write failed");
        });
        failingSession.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(10)), Instant.now()));

        assertThatThrownBy(failingSession::close)
                .isInstanceOf(IOException.class)
                .hasMessage("write failed");
    }

    @Test
    void lifetimeHelpersReturnEmptyWhenMissing() {
        Lifetime empty = new Lifetime() {
            @Override
            public <T> T getInstance(Class<T> type) {
                throw new NoSuchElementException(type.getName());
            }

            @Override
            public <T> void addInstance(Class<T> type, T instance) {
            }

            @Override
            public void onClose(AutoCloseable resource) {}

            @Override
            public <T> Optional<T> findInstance(Class<T> type) {
                try {
                    return Optional.of(getInstance(type));
                } catch (NoSuchElementException e) {
                    return Optional.empty();
                }
            }

            @Override
            public Lifetime open(String scope) {
                return this;
            }

            @Override
            public void close() {
            }
        };

        assertThat(ReportSessions.configurationOf(empty)).isEmpty();

        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        Lifetime populated = new Lifetime() {
            @Override
            public <T> T getInstance(Class<T> type) {
                if (type == Configuration.class) {
                    return type.cast(config);
                }
                throw new NoSuchElementException(type.getName());
            }

            @Override
            public <T> void addInstance(Class<T> type, T instance) {
            }

            @Override
            public void onClose(AutoCloseable resource) {}

            @Override
            public <T> Optional<T> findInstance(Class<T> type) {
                try {
                    return Optional.of(getInstance(type));
                } catch (NoSuchElementException e) {
                    return Optional.empty();
                }
            }

            @Override
            public Lifetime open(String scope) {
                return this;
            }

            @Override
            public void close() {
            }
        };

        assertThat(ReportSessions.configurationOf(populated)).contains(config);
    }

    @Test
    void propagatesIllegalStateOnClosedLifetimeAndWrapsCheckedExceptionsAndInterrupts() throws Exception {
        Lifetime closed = new Lifetime() {
            @Override
            public <T> T getInstance(Class<T> type) {
                throw new IllegalStateException("closed");
            }

            @Override
            public <T> void addInstance(Class<T> type, T instance) {
            }

            @Override
            public void onClose(AutoCloseable resource) {}

            @Override
            public <T> Optional<T> findInstance(Class<T> type) {
                try {
                    return Optional.of(getInstance(type));
                } catch (NoSuchElementException e) {
                    return Optional.empty();
                }
            }

            @Override
            public Lifetime open(String scope) {
                return this;
            }

            @Override
            public void close() {
            }
        };
        assertThatThrownBy(() -> ReportSessions.configurationOf(closed))
                .isInstanceOf(IllegalStateException.class);

        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of());

        ReportSession interruptedSession = ReportSessions.onComplete(snapshot -> {
            throw new InterruptedException("stop");
        });
        interruptedSession.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ZERO), Instant.now()));
        try {
            assertThatThrownBy(interruptedSession::close)
                    .isInstanceOf(IOException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }

        ReportSession noop = event -> { };
        noop.close();
    }

    @Test
    void resourcePathStripsNodeSuffixNormalizesSlashesAndHandlesRunNodes() {
        Descriptor run = new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of());
        Descriptor feature = new Descriptor("features\\shop\\cart.feature:1", Descriptor.Kind.FEATURE, "Cart",
                "feature", null, new Location(1, 1), List.of());
        Descriptor scenario = new Descriptor("features/shop/cart.feature:15@2#1", Descriptor.Kind.SCENARIO, "Buy",
                "scenario", null, new Location(15, 3), List.of());
        Descriptor plain = new Descriptor("features/plain.feature", Descriptor.Kind.FEATURE, "Plain",
                null, null, Location.UNKNOWN, List.of());

        assertThat(ReportSessions.resourcePath(run)).isEmpty();
        assertThat(ReportSessions.resourcePath(feature)).isEqualTo("features/shop/cart.feature");
        assertThat(ReportSessions.resourcePath(scenario)).isEqualTo("features/shop/cart.feature");
        assertThat(ReportSessions.resourcePath(plain)).isEqualTo("features/plain.feature");
        assertThatThrownBy(() -> ReportSessions.resourcePath(null))
                .isInstanceOf(NullPointerException.class);
    }
}
