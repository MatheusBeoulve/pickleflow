package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

/**
 * Tells what a failure means, for failures that mean more than failing: a test framework's assumption that did not
 * hold, which skips what threw it, or another library's way of saying something is not implemented yet, which leaves
 * it pending. The runner finds classifiers with {@link java.util.ServiceLoader} and gives them to the engine.
 *
 * <p>The engine asks the classifiers, in turn, about each failure but a {@link PendingException}, which is always
 * pending; the first answer is taken, and with none the node fails. The node ends with what was thrown, which reports
 * show as it is. A skip stops what a failure stops, unless the classifier that skipped it tells that it
 * {@linkplain #skipsAlone(Throwable) skips alone}.</p>
 *
 * <pre>{@code
 * public final class AbortedFailures implements FailureClassifier {
 *     public @Nullable Status classify(Throwable failure) {
 *         return failure instanceof TestAbortedException ? Status.SKIPPED : null;
 *     }
 * }
 * }</pre>
 *
 * @since 0.1.0
 */
public interface FailureClassifier {

    /**
     * @return the order in which this classifier is asked; lower runs first
     */
    default int order() {
        return 0;
    }

    /**
     * @param failure what a node, or an around of it, threw
     * @return {@link Status#SKIPPED} or {@link Status#PENDING} for a failure it knows, {@link Status#FAILED} to have it
     *         fail whatever the classifiers after it say, or {@code null} to leave it to them; {@link Status#PASSED} is
     *         taken as {@link Status#FAILED}, as a failure never passes
     */
    @Nullable Status classify(Throwable failure);

    /**
     * Whether a failure this classifier skips skips only the node that threw it, such as a step another library skips
     * on a condition: the nodes after it run on, and its parent ends as it would had it passed. Otherwise a skip, as a
     * failure, stops its parent's other children where that parent stops on a child's failure.
     *
     * @param failure what a node threw, which {@link #classify(Throwable)} of this classifier skips
     * @return {@code true} when it skips only that node; {@code false} by default
     * @since 0.1.0
     */
    default boolean skipsAlone(Throwable failure) {
        return false;
    }
}
