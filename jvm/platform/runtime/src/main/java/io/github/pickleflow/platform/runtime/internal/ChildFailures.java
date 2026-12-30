package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static io.github.pickleflow.platform.runtime.internal.EngineRun.suppress;

/**
 * The children of a container that failed, are pending, or were skipped by what they threw, in the order they
 * ended; but not those skipped alone, which end only themselves.
 */
final class ChildFailures {
    private @Nullable Throwable firstFailed;
    private @Nullable Throwable firstPending;
    private @Nullable Throwable firstSkipped;
    private final List<Throwable> others = new ArrayList<>();
    private final Predicate<Throwable> skipsAlone;

    /**
     * @param skipsAlone whether a failure that skipped a child skips only that child
     */
    ChildFailures(Predicate<Throwable> skipsAlone) {
        this.skipsAlone = skipsAlone;
    }

    synchronized void record(Result result) {
        Throwable failure = result.failure();
        if (failure == null || (result.status() == Status.SKIPPED && skipsAlone.test(failure))) {
            return;
        }
        if (result.status() == Status.FAILED && firstFailed == null) {
            firstFailed = failure;
        } else if (result.status() == Status.PENDING && firstPending == null) {
            firstPending = failure;
        } else if (result.status() == Status.SKIPPED) {
            // a skip tells of no failure, to be suppressed in another: only the first one is kept
            if (firstSkipped == null) {
                firstSkipped = failure;
            }
        } else {
            others.add(failure);
        }
    }

    synchronized boolean any() {
        return firstFailed != null || firstPending != null || firstSkipped != null;
    }

    /**
     * Throws the first failure, else the first pending, with the others suppressed in it, else what skipped the
     * first child skipped by what it threw.
     */
    synchronized void rethrow() throws Throwable {
        Throwable thrown = firstFailed != null ? firstFailed : firstPending;
        if (thrown == null) {
            if (firstSkipped != null) {
                throw firstSkipped;
            }
            return;
        }
        if (firstFailed != null && firstPending != null) {
            suppress(thrown, firstPending);
        }
        for (Throwable other : others) {
            suppress(thrown, other);
        }
        throw thrown;
    }
}
