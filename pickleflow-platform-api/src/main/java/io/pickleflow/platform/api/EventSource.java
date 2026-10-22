package io.pickleflow.platform.api;

import java.util.function.Consumer;

/**
 * Consumer capability for subscribing typed listeners to {@link Event}s.
 */
public interface EventSource {

    /**
     * Subscribes {@code listener} for events assignable to {@code type} in ascending {@code order} (lower runs first).
     *
     * @param type     event type filter
     * @param order    ordering priority (lower runs first)
     * @param listener observer callback
     * @param <T>      event type
     */
    <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener);
}
