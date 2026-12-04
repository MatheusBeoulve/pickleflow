package io.pickleflow.platform.api;

/**
 * What a run publishes about its nodes: {@link Started} and {@link Finished} for every attempt, then {@link Completed}
 * once, with how the node ended after its policies.
 */
public sealed interface Event permits Started, Finished, Completed {

    /**
     * @return the node the event is about
     */
    Node node();
}
