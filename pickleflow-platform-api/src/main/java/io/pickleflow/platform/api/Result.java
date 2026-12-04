package io.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;

/**
 * How a node's run ended.
 *
 * @param status   how it ended
 * @param failure  why, when it failed or is pending; {@code null} otherwise
 * @param duration how long it took
 */
public record Result(Status status, @Nullable Throwable failure, Duration duration) {

    /**
     * @throws NullPointerException if {@code status} or {@code duration} is {@code null}
     */
    public Result {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(duration, "duration");
    }
}
