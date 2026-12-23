package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * What went wrong. The same failure, told of again by a node that holds the one that failed, keeps its id, so a
 * report tells of it once.
 *
 * @param id         what identifies it within the run
 * @param message    its message, or {@code null} when it has none
 * @param type       its type, as the producer's language names it
 * @param trace      where it went wrong, as the producer's language prints it, its causes and suppressed failures
 *                   included; may be empty
 * @param causeId    the id of the failure that caused it, or {@code null}
 * @param suppressed what failed while handling it, such as closing what it ran in
 * @since 0.1.0
 */
public record Failure(String id, @Nullable String message, String type, String trace, @Nullable String causeId,
                      List<Failure> suppressed) {

    /**
     * @throws NullPointerException     if a component but {@code message} or {@code causeId} is {@code null}
     * @throws IllegalArgumentException if {@code id} is blank
     */
    public Failure {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("a failure needs an id");
        }
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(trace, "trace");
        suppressed = List.copyOf(suppressed);
    }
}
