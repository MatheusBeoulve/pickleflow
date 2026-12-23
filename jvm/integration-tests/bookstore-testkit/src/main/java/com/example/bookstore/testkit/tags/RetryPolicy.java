package com.example.bookstore.testkit.tags;

import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;

/** What {@link Retry} does. */
public final class RetryPolicy implements Middleware {

    private final int attempts;

    public RetryPolicy(Retry retry) {
        if (retry.attempts() < 1) {
            throw new IllegalArgumentException("@Retry(attempts) must be at least 1, not " + retry.attempts());
        }
        this.attempts = retry.attempts();
    }

    @Override
    public void execute(Execution scenario) throws Throwable {
        for (int attempt = 1; ; attempt++) {
            try {
                scenario.proceed();
                return;
            } catch (AssertionError failure) {
                if (attempt == attempts) {
                    throw failure;
                }
            }
        }
    }
}
