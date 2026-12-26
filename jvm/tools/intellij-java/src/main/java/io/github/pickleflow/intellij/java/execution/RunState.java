package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.testframework.AbstractTestProxy;

/**
 * How a node of a run is, as the gutter and the test tree tell it: running, passed, a failed assertion, an error, or
 * none of these, such as skipped, ignored or stopped.
 *
 * <p>Read from the magnitude IntelliJ gives a test, the number its test proxies answer with and its stored results
 * keep, whose values are part of that stored format.</p>
 */
public enum RunState {

    /** It runs. */
    RUNNING,
    /** It passed. */
    PASSED,
    /** An assertion failed in it. */
    FAILED,
    /** Something other than an assertion failed in it. */
    ERROR,
    /** It ran to no result to show: skipped, ignored, not run, or stopped. */
    NONE;

    /** IntelliJ's magnitudes, as its stored test results keep them. */
    private static final int COMPLETE = 1;
    private static final int RUNNING_MAGNITUDE = 3;
    private static final int FAILED_MAGNITUDE = 6;
    private static final int ERROR_MAGNITUDE = 8;

    /** Whether it failed: a failed assertion, or an error. */
    public boolean failed() {
        return this == FAILED || this == ERROR;
    }

    /** The state of a test with IntelliJ's {@code magnitude}, as a test proxy answers or a stored result keeps it. */
    public static RunState ofMagnitude(int magnitude) {
        return switch (magnitude) {
            case RUNNING_MAGNITUDE -> RUNNING;
            case COMPLETE -> PASSED;
            case FAILED_MAGNITUDE -> FAILED;
            case ERROR_MAGNITUDE -> ERROR;
            default -> NONE;
        };
    }

    /** The state of {@code test} now. */
    public static RunState of(AbstractTestProxy test) {
        return test.isInProgress() ? RUNNING : ofMagnitude(test.getMagnitude());
    }
}
