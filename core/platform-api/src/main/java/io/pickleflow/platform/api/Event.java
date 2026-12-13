package io.pickleflow.platform.api;

import java.time.Instant;

/**
 * What a run publishes about its nodes: {@link Started} and {@link Finished} for every attempt, then {@link Completed}
 * once, with how the node ended after its policies.
 *
 * @since 0.1.0
 */
public sealed interface Event permits Started, Finished, Completed {

    /**
     * @return the node the event is about
     */
    Node node();

    /**
     * @return when the event occurred
     */
    Instant timestamp();
}
