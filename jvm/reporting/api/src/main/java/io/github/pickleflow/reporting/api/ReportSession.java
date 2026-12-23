package io.github.pickleflow.reporting.api;

import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;

import java.io.Closeable;
import java.io.IOException;

/**
 * Per-run reporting session receiving {@link Event}s and closed after the run completes, before the run
 * {@link io.github.pickleflow.injection.api.Lifetime} closes.
 *
 * <p>Implementations of {@link #close()} should be idempotent.</p>
 */
@FunctionalInterface
public interface ReportSession extends EventListener, Closeable {

    @Override
    void on(Event event);

    @Override
    default void close() throws IOException {
    }
}
