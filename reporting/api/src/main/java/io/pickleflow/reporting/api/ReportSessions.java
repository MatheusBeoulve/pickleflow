package io.pickleflow.reporting.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Composable helpers for building {@link ReportSession}s and looking up optional run services from {@link Lifetime}.
 */
public final class ReportSessions {

    private ReportSessions() {
    }

    /**
     * Wraps {@code delegate} so {@link ReportSession#on(Event)} and {@link ReportSession#close()} are serialized per
     * session, allowing non-thread-safe sinks (such as {@link java.io.PrintStream} or {@link java.io.Writer}) to run
     * safely under concurrent execution. {@link ReportSession#close()} is idempotent.
     *
     * @param delegate underlying session
     * @return serialized session
     */
    public static ReportSession sequential(ReportSession delegate) {
        Objects.requireNonNull(delegate, "delegate");
        Object lock = new Object();
        AtomicBoolean closed = new AtomicBoolean();
        return new ReportSession() {
            @Override
            public void on(Event event) {
                Objects.requireNonNull(event, "event");
                synchronized (lock) {
                    delegate.on(event);
                }
            }

            @Override
            public void close() throws IOException {
                synchronized (lock) {
                    if (closed.compareAndSet(false, true)) {
                        delegate.close();
                    }
                }
            }
        };
    }

    /**
     * Returns a session that accumulates events thread-safely and invokes {@code consumer} once with the completed
     * {@link RunSnapshot} when {@link ReportSession#close()} is called.
     *
     * @param consumer end-of-run snapshot consumer
     * @return accumulating session
     */
    public static ReportSession onComplete(ThrowingConsumer<RunSnapshot> consumer) {
        return onComplete(null, consumer);
    }

    /**
     * Returns a session that accumulates events thread-safely, resolves names via {@code resolver} when present, and
     * invokes {@code consumer} once with the completed {@link RunSnapshot} when {@link ReportSession#close()} is called.
     *
     * @param resolver optional run-scoped resolver
     * @param consumer end-of-run snapshot consumer
     * @return accumulating session
     */
    public static ReportSession onComplete(@Nullable Resolver resolver, ThrowingConsumer<RunSnapshot> consumer) {
        Objects.requireNonNull(consumer, "consumer");
        RunAccumulator accumulator = new RunAccumulator(resolver);
        AtomicBoolean closed = new AtomicBoolean();
        return new ReportSession() {
            @Override
            public void on(Event event) {
                accumulator.record(event);
            }

            @Override
            public void close() throws IOException {
                if (closed.compareAndSet(false, true)) {
                    Optional<RunSnapshot> snapshot = accumulator.snapshot();
                    if (snapshot.isPresent()) {
                        try {
                            consumer.accept(snapshot.get());
                        } catch (IOException | RuntimeException | Error e) {
                            throw e;
                        } catch (Exception e) {
                            if (e instanceof InterruptedException) {
                                Thread.currentThread().interrupt();
                            }
                            throw new IOException(e);
                        }
                    }
                }
            }
        };
    }

    /**
     * Looks up the active {@link Configuration} from {@code lifetime}, or empty if none is registered.
     *
     * @param lifetime active run lifetime
     * @return configuration if bound
     */
    public static Optional<Configuration> configurationOf(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        return findOptional(lifetime, Configuration.class);
    }

    /**
     * Looks up the active {@link Resolver} from {@code lifetime}, or empty if none is registered.
     *
     * @param lifetime active run lifetime
     * @return resolver if bound
     */
    public static Optional<Resolver> resolverOf(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        return findOptional(lifetime, Resolver.class);
    }

    private static <T> Optional<T> findOptional(Lifetime lifetime, Class<T> type) {
        try {
            return Optional.of(lifetime.getInstance(type));
        } catch (NoSuchElementException | IllegalStateException ignored) {
            return Optional.empty();
        }
    }
}
