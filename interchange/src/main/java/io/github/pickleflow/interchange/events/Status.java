package io.github.pickleflow.interchange.events;

/**
 * How something that ran ended.
 *
 * @since 0.1.0
 */
public enum Status {
    /** It passed. */
    PASSED,
    /** It failed. */
    FAILED,
    /** It did not run. */
    SKIPPED,
    /** It is not written yet. */
    PENDING
}
