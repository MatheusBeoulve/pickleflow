package io.github.pickleflow.cli.workspace;

import java.util.List;
import java.util.Objects;

/**
 * Configuration for an external vocabulary producer command declared in {@code pickleflow.json}.
 *
 * @param name  human-readable producer identifier
 * @param run   shell command producing vocabulary JSON files
 * @param watch glob patterns of source files triggering this producer when watching
 */
public record ProducerConfig(String name, String run, List<String> watch) {

    /**
     * Validates and defensively copies producer fields.
     */
    public ProducerConfig {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Producer 'name' must not be blank");
        }
        Objects.requireNonNull(run, "run");
        if (run.isBlank()) {
            throw new IllegalArgumentException("Producer '" + name + "' requires a non-blank 'run' command");
        }
        watch = watch.stream()
                .map(pattern -> Objects.requireNonNull(pattern, "watch pattern"))
                .filter(pattern -> !pattern.isBlank())
                .toList();
    }
}
