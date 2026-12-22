package io.pickleflow.it.polyglot.java;

import io.pickleflow.platform.api.ConfigurationScope;
import io.pickleflow.platform.api.Configurer;

import java.util.concurrent.atomic.AtomicInteger;

public final class JavaRetryConfigurer implements Configurer {

    public static final AtomicInteger CONFIGURED = new AtomicInteger();

    private final JavaRetry retry;

    public JavaRetryConfigurer(JavaRetry retry) {
        this.retry = retry;
    }

    @Override
    public void configure(ConfigurationScope scope) {
        if (retry.max() < 1) {
            throw new IllegalArgumentException("max must be >= 1");
        }
        CONFIGURED.incrementAndGet();
    }
}
