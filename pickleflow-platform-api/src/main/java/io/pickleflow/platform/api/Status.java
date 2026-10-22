package io.pickleflow.platform.api;

/**
 * Terminal outcome status of a {@link TestNode} or action execution.
 */
public enum Status {
    PASSED,
    FAILED,
    SKIPPED,
    PENDING
}
