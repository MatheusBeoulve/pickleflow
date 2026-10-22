package io.pickleflow.platform;

import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.SuiteFactory;

import java.util.Objects;

/**
 * {@link SuiteFactory} producing {@link DefaultSuite} trees for serial, parallel, and worker-pooled execution.
 */
public final class DefaultSuiteFactory implements SuiteFactory {

    @Override
    public Suite serial(String name) {
        return new DefaultSuite(Objects.requireNonNull(name, "name"), 1);
    }

    @Override
    public Suite parallel(String name) {
        return new DefaultSuite(Objects.requireNonNull(name, "name"), Integer.MAX_VALUE);
    }

    @Override
    public Suite pool(String name, int maxConcurrency) {
        Objects.requireNonNull(name, "name");
        if (maxConcurrency <= 0) {
            throw new IllegalArgumentException("maxConcurrency must be positive: " + maxConcurrency);
        }
        return new DefaultSuite(name, maxConcurrency);
    }
}
