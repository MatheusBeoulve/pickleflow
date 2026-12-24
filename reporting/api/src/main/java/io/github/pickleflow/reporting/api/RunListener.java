package io.github.pickleflow.reporting.api;

import io.github.pickleflow.interchange.events.RunEvent;

/**
 * What a report is: told of one run's {@linkplain RunEvent events}, then closed once the run has completed.
 *
 * <p>The run's host tells it of the events one at a time, in the order they happened, from the run's
 * {@linkplain io.github.pickleflow.interchange.events.Plan plan} on, from whatever threads the run uses: an
 * implementation needs no locks. It closes it once, after the last event, or when the run is cut short. One instance
 * serves one run.</p>
 *
 * @since 0.1.0
 */
public interface RunListener extends AutoCloseable {

    /**
     * @param event what happened
     */
    void on(RunEvent event);

    /**
     * Finishes what it writes, with what it was told of.
     */
    @Override
    void close();
}
