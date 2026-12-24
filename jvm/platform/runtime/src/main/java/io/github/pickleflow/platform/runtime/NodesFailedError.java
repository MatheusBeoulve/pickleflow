package io.github.pickleflow.platform.runtime;

import org.jspecify.annotations.Nullable;

import java.io.Serial;

/**
 * The failure of a run whose own node passed while nodes in it failed: it names them, its cause the first one's failure.
 * Each of those failures is the outcome of its node's {@link io.github.pickleflow.platform.api.Completed} as well, so a runner
 * that reports nodes one by one has reported them already.
 */
public final class NodesFailedError extends AssertionError {

    @Serial
    private static final long serialVersionUID = 1L;

    NodesFailedError(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
