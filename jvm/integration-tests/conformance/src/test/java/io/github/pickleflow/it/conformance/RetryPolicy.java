package io.github.pickleflow.it.conformance;

import io.github.pickleflow.platform.api.Attributed;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Value;

import java.util.Map;

/** What {@link Retry} does: runs a failing scenario again, until it passes or has run {@code attempts} times. */
public final class RetryPolicy implements Middleware, Attributed {

    private final int attempts;

    public RetryPolicy(Retry retry) {
        this.attempts = retry.attempts();
    }

    @Override
    public Map<String, Value> attributes() {
        return Map.of(Policy.RERUNS, new Value.Flag(attempts > 1));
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
