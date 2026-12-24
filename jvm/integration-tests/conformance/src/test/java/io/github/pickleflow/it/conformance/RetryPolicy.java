package io.github.pickleflow.it.conformance;

import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.PendingException;

/** What {@link Retry} does: runs a failing scenario again, until it passes or has run {@code attempts} times. */
public final class RetryPolicy implements Middleware {

    private final int attempts;

    public RetryPolicy(Retry retry) {
        this.attempts = retry.attempts();
    }

    @Override
    public void execute(Execution scenario) throws Throwable {
        for (int attempt = 1; ; attempt++) {
            try {
                scenario.proceed();
                return;
            } catch (PendingException pending) {
                throw pending;
            } catch (Throwable failure) {
                if (attempt >= attempts) {
                    throw failure;
                }
            }
        }
    }
}
