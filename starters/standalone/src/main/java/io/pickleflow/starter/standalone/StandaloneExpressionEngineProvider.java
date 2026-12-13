package io.pickleflow.starter.standalone;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.spel.SpelExpressionEngine;
import io.pickleflow.runner.core.ExpressionEngineProvider;

/**
 * Default standalone {@link ExpressionEngineProvider} backed by {@link SpelExpressionEngine}.
 */
@ServiceProvider(ExpressionEngineProvider.class)
public final class StandaloneExpressionEngineProvider implements ExpressionEngineProvider {

    /** Creates a new standalone expression engine provider for {@link java.util.ServiceLoader}. */
    public StandaloneExpressionEngineProvider() {}

    @Override
    public ExpressionEngine create(Configuration configuration, ClassLoader loader) {
        return new SpelExpressionEngine();
    }
}
