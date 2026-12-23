package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;

/**
 * Runs an execution tree; implemented by the runtime.
 *
 * @since 0.1.0
 */
public interface Engine {

    /**
     * Runs {@code root} and its descendants as {@link Node} describes, inside {@code lifetime}, publishing their events
     * to {@code listener}.
     *
     * <p>The caller opens {@code lifetime} and closes it after this method returns, so what it gets from that lifetime,
     * such as the glue {@code listener} calls, outlives every event of the run, the root's included.</p>
     *
     * <p>The engine:</p>
     * <ul>
     *   <li>checks the tree before running any node: every {@link Descriptor#id() id} is unique, and every
     *       {@link Permit} naming one pool declares the same {@link Permit#size() size};</li>
     *   <li>records failures, {@link AssertionError} included, in the {@link Result} of the node they end, and keeps
     *       running what they do not stop; only {@link VirtualMachineError}s propagate;</li>
     *   <li>ends an attempt whose lifetime throws on closing {@link Status#FAILED} with that exception when the attempt
     *       would have ended {@link Status#PASSED} or {@link Status#SKIPPED}, and otherwise adds the exception as
     *       suppressed to the attempt's failure or {@link PendingException};</li>
     *   <li>never lets an exception thrown by {@code listener} change a result or stop the run;</li>
     *   <li>when the calling thread is interrupted, starts no further node, completes the unstarted ones
     *       {@link Status#SKIPPED}, returns normally, and leaves the thread's interrupt flag set.</li>
     * </ul>
     *
     * @param root     the tree's root
     * @param lifetime where the root's policies run and its lifetime, if any, is opened from
     * @param listener receives the events
     * @return how the root ended, as its {@link Completed} event says
     * @throws IllegalArgumentException if two nodes share an id, or two permits of one pool declare different sizes
     */
    Result run(Node root, Lifetime lifetime, EventListener listener);
}
