package com.acme.shop.tags;

import io.github.pickleflow.platform.api.Attributed;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Value;

import java.util.Map;

public final class RetryPolicy implements Middleware, Attributed {

    private final Retry retry;

    public RetryPolicy(Retry retry) {
        this.retry = retry;
    }

    @Override
    public Map<String, Value> attributes() {
        return Map.of(Policy.RERUNS, new Value.Flag(retry.max() > 1));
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
