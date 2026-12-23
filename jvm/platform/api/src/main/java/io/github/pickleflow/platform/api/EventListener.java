package io.github.pickleflow.platform.api;

/**
 * Receives a run's {@link Event}s, possibly from several threads at once.
 *
 * @since 0.1.0
 */
@FunctionalInterface
public interface EventListener {

    /**
     * @param event what happened
     */
    void on(Event event);
}
