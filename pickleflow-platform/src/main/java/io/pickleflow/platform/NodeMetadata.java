package io.pickleflow.platform;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable structural and source metadata attached to a {@link DefaultSuite} node.
 *
 * @param kind          logical role of the node
 * @param executionMode concurrency mode used when executing the node's work
 * @param groupName     optional {@code @Group} bucket name when the node belongs to a group
 * @param sourceUri     source {@code .feature} URI, or {@code null}
 * @param line          1-based line number in the source document, or {@code 0} when unknown
 * @param tags          normalized tag names (without leading {@code @})
 */
public record NodeMetadata(
        Kind kind,
        ExecutionMode executionMode,
        @Nullable String groupName,
        @Nullable URI sourceUri,
        int line,
        Set<String> tags
) {

    /** Logical specification tree node kinds. */
    public enum Kind {
        SUITE,
        FEATURE,
        RULE,
        OUTLINE,
        SCENARIO,
        GROUP,
        CUSTOM
    }

    /** Execution scheduling mode for a node or container. */
    public enum ExecutionMode {
        SERIAL,
        PARALLEL,
        POOL
    }

    public NodeMetadata {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(executionMode, "executionMode");
        tags = tags == null || tags.isEmpty() ? Set.of() : Set.copyOf(tags);
    }

    /**
     * Infers the {@link ExecutionMode} from a {@link DefaultSuite} concurrency cap.
     *
     * @param maxConcurrency worker concurrency cap
     * @return execution mode
     */
    public static ExecutionMode executionModeFor(int maxConcurrency) {
        if (maxConcurrency <= 1) {
            return ExecutionMode.SERIAL;
        }
        return maxConcurrency == Integer.MAX_VALUE ? ExecutionMode.PARALLEL : ExecutionMode.POOL;
    }

    /**
     * Returns default metadata for programmatically constructed suites.
     *
     * @param maxConcurrency worker concurrency cap
     * @return custom metadata descriptor
     */
    public static NodeMetadata custom(int maxConcurrency) {
        return new NodeMetadata(Kind.CUSTOM, executionModeFor(maxConcurrency), null, null, 0, Set.of());
    }
}
