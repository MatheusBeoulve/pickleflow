package io.pickleflow.it.standalone;

import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Middleware;

public final class RetryPolicy implements Middleware {

    private final Retry retry;

    public RetryPolicy(Retry retry) {
        this.retry = retry;
    }

    @Override
    public void execute(Execution execution) throws Throwable {
        int maxAttempts = Math.max(1, retry.max());
        for (int attempt = 1; ; attempt++) {
            try {
                execution.proceed();
                return;
            } catch (AssertionError failure) {
                if (attempt >= maxAttempts) {
                    throw failure;
                }
            }
        }
    }
}
