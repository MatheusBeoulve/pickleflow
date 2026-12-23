package io.github.pickleflow.reporting.api;

import io.github.pickleflow.interchange.events.RunEvent;

/**
 * What writes one run's report: told of each of the run's events in the order they happen, from its
 * {@link io.github.pickleflow.interchange.events.Plan plan} on, then closed once the run has completed.
 *
 * <p>A host tells a session of one event at a time unless the session says it may be told of several at once.
 * Closing it again does nothing.</p>
 *
 * @since 0.1.0
 */
public interface ReportSession extends AutoCloseable {

    /**
     * @param event what happened
     */
    void on(RunEvent event);

    /**
     * Finishes the report, with what it was told of, and lets go of what it holds.
     *
     * @throws java.io.UncheckedIOException if the report cannot be written
     */
    @Override
    void close();
}
