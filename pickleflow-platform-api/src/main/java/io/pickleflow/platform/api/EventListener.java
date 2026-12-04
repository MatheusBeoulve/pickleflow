package io.pickleflow.platform.api;

/** Receives a run's {@link Event}s, possibly from several threads at once. */
@FunctionalInterface
public interface EventListener {

    /**
     * @param event what happened
     */
    void on(Event event);
}
