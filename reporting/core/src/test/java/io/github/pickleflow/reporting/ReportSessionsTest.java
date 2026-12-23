package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.reporting.api.ReportSession;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.AT;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.passed;
import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.run;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportSessionsTest {

    private static final Plan PLAN = new Plan("test", run(List.of()), AT);
    private static final NodeCompleted RUN_PASSED = new NodeCompleted("run", 1, passed(10), AT);

    @Test
    void sequentialTellsOfOneEventAtATimeAndClosesOnce() throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        List<RunEvent> seen = new ArrayList<>();

        ReportSession session = ReportSessions.sequential(new ReportSession() {
            @Override
            public void on(RunEvent event) {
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

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            workers.add(Thread.ofVirtual().start(() -> {
                try {
                    start.await();
                    session.on(RUN_PASSED);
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
    void onCompleteWritesOnceOnCloseAndOnlyARunItWasToldThePlanOf() {
        AtomicInteger calls = new AtomicInteger();
        ReportSession planned = ReportSessions.onComplete(snapshot -> calls.incrementAndGet());
        planned.on(PLAN);
        planned.on(RUN_PASSED);
        planned.close();
        planned.close();
        assertThat(calls.get()).isEqualTo(1);

        ReportSession unplanned = ReportSessions.onComplete(snapshot -> calls.incrementAndGet());
        unplanned.on(RUN_PASSED);
        unplanned.close();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void onCompleteTellsOfWhatWritingThrew() {
        ReportSession failing = ReportSessions.onComplete(snapshot -> {
            throw new IOException("write failed");
        });
        failing.on(PLAN);
        assertThatThrownBy(failing::close)
                .isInstanceOf(UncheckedIOException.class)
                .hasRootCauseMessage("write failed");

        ReportSession interrupted = ReportSessions.onComplete(snapshot -> {
            throw new InterruptedException("stop");
        });
        interrupted.on(PLAN);
        try {
            assertThatThrownBy(interrupted::close)
                    .isInstanceOf(UncheckedIOException.class)
                    .hasRootCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
