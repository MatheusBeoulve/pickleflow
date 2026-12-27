package io.github.pickleflow.runner.junit5;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;
import org.opentest4j.TestAbortedException;

import java.util.Set;

/**
 * JUnit's assumptions that did not hold skip what threw them, as JUnit aborts a test: JUnit 5's
 * {@link TestAbortedException}, and JUnit 4's {@code AssumptionViolatedException}, read by name so that JUnit 4 need
 * not be on the class path.
 */
@ServiceProvider(FailureClassifier.class)
public final class AbortedFailures implements FailureClassifier {

    private static final Set<String> JUNIT4_ASSUMPTIONS = Set.of("org.junit.AssumptionViolatedException",
            "org.junit.internal.AssumptionViolatedException");

    /** A classifier, for {@link java.util.ServiceLoader}. */
    public AbortedFailures() {}

    @Override
    public @Nullable Status classify(Throwable failure) {
        if (failure instanceof TestAbortedException) {
            return Status.SKIPPED;
        }
        for (Class<?> type = failure.getClass(); type != null; type = type.getSuperclass()) {
            if (JUNIT4_ASSUMPTIONS.contains(type.getName())) {
                return Status.SKIPPED;
            }
        }
        return null;
    }
}
