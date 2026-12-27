package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;

/**
 * How something that ran ended.
 *
 * @param status   how it ended
 * @param duration how long it took
 * @param failure  why it failed, is pending, or was skipped by what it threw, or {@code null} when not known or when
 *                 nothing was thrown
 * @since 0.1.0
 */
public record Outcome(Status status, Duration duration, @Nullable Failure failure) {

    /**
     * @throws NullPointerException     if {@code status} or {@code duration} is {@code null}
     * @throws IllegalArgumentException if {@code duration} is negative
     */
    public Outcome {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(duration, "duration");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration cannot be negative: " + duration);
        }
    }
}
