package io.pickleflow.platform.api;

import java.util.Objects;

/**
 * An attempt of a node started, its constraints held.
 *
 * @param node    the node
 * @param attempt which attempt, from {@code 1}
 */
public record Started(Node node, int attempt) implements Event {

    /**
     * @throws NullPointerException if {@code node} is {@code null}
     */
    public Started {
        Objects.requireNonNull(node, "node");
    }
}
