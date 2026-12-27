package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;

/**
 * How a node's run ended.
 *
 * @param status   how it ended
 * @param failure  what ended it: the failure for {@link Status#FAILED} and {@link Status#PENDING}, such as a
 *                 {@link PendingException}, what was thrown for {@link Status#SKIPPED} when something thrown skipped it
 *                 (see {@link FailureClassifier}), and {@code null} for {@link Status#PASSED} and for a skip nothing
 *                 threw
 * @param duration how long it took, non-negative: for an attempt ({@link Finished}), from its {@link Started} to its
 *                 end; for a node ({@link Completed}), from when it holds its constraints to when its policies are
 *                 done, its attempts included, so that waiting for a {@link Lock} or {@link Permit} is no node's time;
 *                 zero for a node that never started
 * @since 0.1.0
 */
public record Result(Status status, @Nullable Throwable failure, Duration duration) {

    /**
     * Validates the result.
     *
     * @throws NullPointerException     if {@code status} or {@code duration} is {@code null}
     * @throws IllegalArgumentException if {@code failure} does not match {@code status}, or {@code duration} is
     *                                  negative
     */
    public Result {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(duration, "duration");
        boolean matches = switch (status) {
            case PASSED -> failure == null;
            case FAILED, PENDING -> failure != null;
            case SKIPPED -> true;
        };
        if (!matches) {
            throw new IllegalArgumentException(status + " cannot end with " + failure);
        }
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration cannot be negative: " + duration);
        }
    }
}
