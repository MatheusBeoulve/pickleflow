package io.github.pickleflow.compat.cucumber.runtime;

import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;

/**
 * Cucumber's pending failures: what a step or hook throws of a class annotated {@code io.cucumber.core.backend.Pending},
 * such as {@link io.cucumber.java.PendingException}, leaves it pending, as in Cucumber, and is reported as thrown. The
 * annotation is read by name, so that Cucumber need not be on the class path.
 */
public final class CucumberFailures implements FailureClassifier {

    private static final String PENDING = "io.cucumber.core.backend.Pending";
    private static final ClassValue<Boolean> PENDING_CLASS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Annotation annotation : type.getAnnotations()) {
                if (annotation.annotationType().getName().equals(PENDING)) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        }
    };

    /** A classifier, for {@link java.util.ServiceLoader}. */
    public CucumberFailures() {}

    @Override
    public @Nullable Status classify(Throwable failure) {
        return PENDING_CLASS.get(failure.getClass()) ? Status.PENDING : null;
    }
}
