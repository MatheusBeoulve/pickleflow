package io.github.pickleflow.platform.api;

/**
 * What a failing or pending child does to its siblings and to its container.
 *
 * @since 0.1.0
 */
public enum OnChildFailure {

    /**
     * Once a child ends {@link Status#FAILED} or {@link Status#PENDING}, no further child starts: the unstarted ones
     * complete {@link Status#SKIPPED}, and those already running finish. The container ends {@link Status#FAILED} if a
     * child failed, {@link Status#PENDING} otherwise, and {@link Execution#proceed()} throws the failure of the first
     * child to fail, or when none failed the {@link PendingException} of the first to be pending, with those of the
     * others added as suppressed. A scenario stops so at its first failing or pending step.
     */
    STOP,

    /**
     * Every child runs, whatever its siblings' results, and the container's result reflects only its own policies,
     * arounds and lifetime, as a feature's or rule's does when one of its scenarios fails or is pending.
     */
    CONTINUE
}
