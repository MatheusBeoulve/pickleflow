package io.pickleflow.platform.api;

import io.pickleflow.injection.api.ObjectContainer;

/** Runs an execution tree; implemented by the runtime. */
public interface Engine {

    /**
     * Runs {@code root} and its descendants, opening their lifetimes in {@code objects} and publishing their events to
     * {@code listener}.
     *
     * @param root     the tree's root
     * @param objects  where lifetimes are opened and glue comes from
     * @param listener receives the events
     * @return how the root's run ended
     * @throws IllegalArgumentException if {@code root} opens no scope or has policies: a policy runs in its parent's
     *                                  lifetime, and the root has no parent; run-wide behavior goes into its arounds
     */
    Result run(Node root, ObjectContainer objects, EventListener listener);
}
