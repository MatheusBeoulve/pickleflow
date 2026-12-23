package io.github.pickleflow.platform.api;

import java.time.Instant;

/**
 * What a run publishes about its nodes: {@link Started} and {@link Finished} for every attempt, with
 * {@link AroundStarted} and {@link AroundFinished} for each of its arounds in between, then {@link Completed} once,
 * with how the node ended after its policies.
 *
 * @since 0.1.0
 */
public sealed interface Event permits Started, AroundStarted, AroundFinished, Finished, Completed {

    /**
     * @return the node the event is about
     */
    Node node();

    /**
     * @return when the event occurred
     */
    Instant timestamp();
}
