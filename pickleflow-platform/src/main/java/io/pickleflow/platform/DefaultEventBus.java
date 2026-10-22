package io.pickleflow.platform;

import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.EventSource;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Thread-safe synchronous event bus implementing both {@link EventPublisher} and {@link EventSource}.
 */
public final class DefaultEventBus implements EventPublisher, EventSource {

    private record Subscription<T extends Event>(Class<T> type, int order, long seq, Consumer<T> listener) {
        void notifyIfMatches(Event event) {
            if (type.isInstance(event)) {
                listener.accept(type.cast(event));
            }
        }
    }

    private final List<Subscription<?>> subscriptions = new CopyOnWriteArrayList<>();
    private final AtomicLong nextSeq = new AtomicLong();

    @Override
    public void publish(Event event) {
        Objects.requireNonNull(event, "event");
        subscriptions.stream()
                .filter(sub -> sub.type().isInstance(event))
                .sorted(Comparator.<Subscription<?>>comparingInt(Subscription::order)
                        .thenComparingLong(Subscription::seq))
                .forEach(sub -> sub.notifyIfMatches(event));
    }

    @Override
    public <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(listener, "listener");
        subscriptions.add(new Subscription<>(type, order, nextSeq.getAndIncrement(), listener));
    }
}
