package io.pickleflow.platform;

import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

/**
 * Classifies thrown failures into PickleFlow {@link Status} outcomes without requiring a compile dependency on
 * JUnit or OpenTest4J.
 */
public final class ExecutionOutcomes {

    private ExecutionOutcomes() {}

    /**
     * Classifies a step, scenario, or suite failure into {@link Status#PENDING}, {@link Status#SKIPPED}, or
     * {@link Status#FAILED}.
     *
     * @param error caught failure, or {@code null} when execution succeeded
     * @return corresponding terminal status
     */
    public static Status classifyFailure(@Nullable Throwable error) {
        if (error == null) {
            return Status.PASSED;
        }
        if (error instanceof PendingException) {
            return Status.PENDING;
        }
        if (isAborted(error)) {
            return Status.SKIPPED;
        }
        return Status.FAILED;
    }

    /**
     * Reports whether {@code error} is an assumption/abort signal ({@code TestAbortedException} or
     * {@code AssumptionViolatedException}).
     *
     * @param error thrown error
     * @return {@code true} when {@code error} represents an aborted assumption
     */
    public static boolean isAborted(Throwable error) {
        for (@Nullable Class<?> type = error.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if ("org.opentest4j.TestAbortedException".equals(name)
                    || "org.junit.AssumptionViolatedException".equals(name)) {
                return true;
            }
        }
        return false;
    }
}
