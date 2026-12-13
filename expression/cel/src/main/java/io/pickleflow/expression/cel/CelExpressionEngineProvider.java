package io.pickleflow.expression.cel;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.PickleFlowRuntime;

import java.util.Objects;

/**
 * {@link ExpressionEngineProvider} supplying {@link CelExpressionEngine} with classpath {@link CelCustomizer}
 * discovery at priority {@value #PRIORITY}, selectable via {@code pickleflow.expression.engine=cel}.
 */
@ServiceProvider(ExpressionEngineProvider.class)
public final class CelExpressionEngineProvider implements ExpressionEngineProvider {

    /** Provider selection priority (lower than standalone SpEL defaults unless explicitly selected). */
    public static final int PRIORITY = -10;

    /** Creates a new CEL expression engine provider for {@link java.util.ServiceLoader}. */
    public CelExpressionEngineProvider() {}

    @Override
    public String name() {
        return "cel";
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ExpressionEngine create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        CelExpressionEngine.Builder builder = CelExpressionEngine.builder().discover(loader);
        configuration.get(PickleFlowRuntime.EXPRESSION_CACHE_SIZE_KEY, Integer.class)
                .ifPresent(builder::cacheSize);
        return builder.build();
    }
}
