package io.github.pickleflow.interchange.events;

import java.time.Instant;

/**
 * One event of a run: its {@link Plan} first, then what happens to its nodes, in the order it happens.
 *
 * @since 0.1.0
 */
public sealed interface RunEvent permits Plan, NodeStarted, NodeFinished, NodeCompleted, AroundStarted,
        AroundFinished, Published {

    /**
     * @return when it happened
     */
    Instant at();
}
