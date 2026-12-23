package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.reporting.api.ReportSession;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sessions made of others: one told of events from several threads at once, and one that writes its report from
 * the {@link RunSnapshot} of a run once it is closed.
 *
 * @since 0.1.0
 */
public final class ReportSessions {

    private ReportSessions() {
    }

    /**
     * @param delegate a session told of one event at a time
     * @return it, told of each event under a lock, so a host may tell it of events from several threads; closing it
     *         again does nothing
     */
    public static ReportSession sequential(ReportSession delegate) {
        Objects.requireNonNull(delegate, "delegate");
        Object lock = new Object();
        AtomicBoolean closed = new AtomicBoolean();
        return new ReportSession() {
            @Override
            public void on(RunEvent event) {
                Objects.requireNonNull(event, "event");
                synchronized (lock) {
                    delegate.on(event);
                }
            }

            @Override
            public void close() {
                if (closed.compareAndSet(false, true)) {
                    synchronized (lock) {
                        delegate.close();
                    }
                }
            }
        };
    }

    /**
     * @param consumer what writes a report from a completed run
     * @return a session gathering a run's events from any thread, then giving {@code consumer} the run's snapshot
     *         once closed, if it was told of the run's plan
     */
    public static ReportSession onComplete(ThrowingConsumer<RunSnapshot> consumer) {
        Objects.requireNonNull(consumer, "consumer");
        RunAccumulator accumulator = new RunAccumulator();
        AtomicBoolean closed = new AtomicBoolean();
        return new ReportSession() {
            @Override
            public void on(RunEvent event) {
                accumulator.record(event);
            }

            @Override
            public void close() {
                if (!closed.compareAndSet(false, true)) {
                    return;
                }
                Optional<RunSnapshot> snapshot = accumulator.snapshot();
                if (snapshot.isEmpty()) {
                    return;
                }
                try {
                    consumer.accept(snapshot.get());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Exception e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    throw new UncheckedIOException(new IOException("cannot write the report", e));
                }
            }
        };
    }
}
