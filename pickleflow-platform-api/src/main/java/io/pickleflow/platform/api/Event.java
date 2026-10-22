package io.pickleflow.platform.api;

import java.time.Instant;

/**
 * Open telemetry/domain event contract emitted via {@link EventPublisher} and observed via {@link EventSource}.
 */
public interface Event {

    /**
     * @return instant the event was emitted
     */
    Instant timestamp();
}
