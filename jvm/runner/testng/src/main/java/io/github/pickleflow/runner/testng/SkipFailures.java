package io.github.pickleflow.runner.testng;

import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;
import org.testng.SkipException;

/**
 * TestNG's {@link SkipException} skips what threw it, as TestNG skips a test, unless it tells it is no skip, as a
 * {@code TimeBombSkipException} past its time does.
 */
public final class SkipFailures implements FailureClassifier {

    /** A classifier, for {@link java.util.ServiceLoader}. */
    public SkipFailures() {}

    @Override
    public @Nullable Status classify(Throwable failure) {
        return failure instanceof SkipException skip && skip.isSkip() ? Status.SKIPPED : null;
    }
}
