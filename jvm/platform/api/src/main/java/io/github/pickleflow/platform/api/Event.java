package io.github.pickleflow.platform.api;

import java.time.Instant;

/**
 * What a run publishes about its nodes: {@link Started} and {@link Finished} for every attempt, with
 * {@link AroundStarted} and {@link AroundFinished} for each of its arounds in between, and what its middleware
 * {@link Published}, then {@link Completed} once, with how the node ended after its policies.
 *
 * <p>Events carry no attempt number: a node's attempts run one after another, so a listener tells them apart by order,
 * its events between one {@link Started} and the next belonging to that attempt, and counts them if it needs to. Why a
 * node runs again is its policy's to tell.</p>
 *
 * @since 0.1.0
 */
public sealed interface Event permits Started, AroundStarted, AroundFinished, Published, Finished, Completed {

    /**
     * @return the node the event is about
     */
    Node node();

    /**
     * @return when the event occurred
     */
    Instant timestamp();
}
