package io.pickleflow.platform.api;

import java.util.Objects;

/**
 * An attempt of a node finished.
 *
 * @param node    the node
 * @param attempt which attempt, from {@code 1}
 * @param result  how it ended
 */
public record Finished(Node node, int attempt, Result result) implements Event {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public Finished {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(result, "result");
    }
}
