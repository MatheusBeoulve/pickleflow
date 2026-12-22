package io.pickleflow.it.polyglot.java;

import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Middleware;

import java.util.concurrent.atomic.AtomicInteger;

public final class JavaRetryPolicy implements Middleware {

    public static final AtomicInteger INVOCATIONS = new AtomicInteger();

    private final JavaRetry retry;

    public JavaRetryPolicy(JavaRetry retry) {
        this.retry = retry;
    }

    @Override
    public void execute(Execution execution) throws Throwable {
        INVOCATIONS.incrementAndGet();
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
