package io.pickleflow.platform;

import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.TestNode;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * Lifecycle of the {@link TestNode}s inside a {@link DefaultSuite} run, published by
 * {@link DefaultSuite#run(io.pickleflow.platform.api.Context, java.util.function.Predicate)}.
 *
 * <p>Each node gets either {@link Skipped} or {@link Started} followed by {@link Finished}.</p>
 */
public sealed interface NodeEvent extends Event
        permits NodeEvent.Started, NodeEvent.Finished, NodeEvent.Skipped {

    /**
     * @return the node this event is about
     */
    TestNode node();

    /**
     * Emitted when a node starts running.
     *
     * @param timestamp event instant
     * @param node      started node
     */
    record Started(Instant timestamp, TestNode node) implements NodeEvent {

        public Started {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(node, "node");
        }
    }

    /**
     * Emitted when a node finishes.
     *
     * @param timestamp event instant
     * @param node      finished node
     * @param failure   failure of the node itself, or {@code null}; failures of child nodes are reported on them
     */
    record Finished(Instant timestamp, TestNode node, @Nullable Throwable failure) implements NodeEvent {

        public Finished {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(node, "node");
        }
    }

    /**
     * Emitted instead of {@link Started} when a middleware did not proceed into the node.
     *
     * @param timestamp event instant
     * @param node      skipped node
     */
    record Skipped(Instant timestamp, TestNode node) implements NodeEvent {

        public Skipped {
            Objects.requireNonNull(timestamp, "timestamp");
            Objects.requireNonNull(node, "node");
        }
    }
}
