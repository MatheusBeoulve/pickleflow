package io.github.pickleflow.reporting.api;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;

import java.io.IOException;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Composable helpers for building {@link ReportSession}s and looking up optional run services from {@link Lifetime}.
 */
public final class ReportSessions {

    /** The {@code :line@scenario#duplicate} suffix of a PickleFlow node id. */
    private static final Pattern ID_SUFFIX = Pattern.compile(":\\d+(?:@\\d+)?(?:#\\d+)?$");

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
        Objects.requireNonNull(consumer, "consumer");
        RunAccumulator accumulator = new RunAccumulator();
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
     * Returns the feature file resource path a descriptor id begins with, without its line, scenario, and duplicate
     * suffix, normalized to forward slashes. Returns an empty string for {@link Descriptor.Kind#RUN} nodes.
     *
     * @param descriptor node descriptor
     * @return normalized resource path, or empty string for the root run node
     */
    public static String resourcePath(Descriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        if (descriptor.kind() == Descriptor.Kind.RUN) {
            return "";
        }
        return ID_SUFFIX.matcher(descriptor.id()).replaceFirst("").replace('\\', '/');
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

    private static <T> Optional<T> findOptional(Lifetime lifetime, Class<T> type) {
        try {
            return Optional.of(lifetime.getInstance(type));
        } catch (NoSuchElementException ignored) {
            return Optional.empty();
        }
    }
}
