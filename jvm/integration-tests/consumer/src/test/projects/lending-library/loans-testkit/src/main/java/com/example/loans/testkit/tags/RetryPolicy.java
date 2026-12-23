package com.example.loans.testkit.tags;

import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;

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
            } catch (AssertionError failure) {
                if (attempt >= attempts) {
                    throw failure;
                }
            }
        }
    }
}
