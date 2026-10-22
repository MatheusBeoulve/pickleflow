package io.pickleflow.platform.api;

/**
 * Producer capability for publishing {@link Event}s during execution.
 */
@FunctionalInterface
public interface EventPublisher {

    /**
     * Publishes {@code event} to subscribed listeners.
     *
     * @param event event to emit
     */
    void publish(Event event);
}
