package io.github.pickleflow.platform.api;

/**
 * How a node's run ended.
 *
 * @since 0.1.0
 */
public enum Status {
    /** It ran and nothing failed. */
    PASSED,
    /** It, or a child stopping it, failed. */
    FAILED,
    /**
     * It did not run, such as a step after a failing one, or a node a middleware did not proceed; or what it threw
     * skips it, as a {@link FailureClassifier} tells, such as an assumption that did not hold.
     */
    SKIPPED,
    /**
     * It is not implemented yet: it, or a child stopping it, threw a {@link PendingException}, or what a
     * {@link FailureClassifier} tells is pending.
     */
    PENDING
}
