package io.github.pickleflow.runner.junit5.internal;

import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Listener delegating events to the active JUnit execution listener once
 * {@link io.github.pickleflow.runner.junit5.PickleFlowTestEngine#execute PickleFlowTestEngine.execute} starts.
 */
public final class DelegatingListener implements EventListener {

    private final AtomicReference<@Nullable EventListener> delegate = new AtomicReference<>();

    public void setDelegate(@Nullable EventListener delegate) {
        this.delegate.set(delegate);
    }

    @Override
    public void on(Event event) {
        EventListener current = delegate.get();
        if (current != null) {
            current.on(event);
        }
    }
}
