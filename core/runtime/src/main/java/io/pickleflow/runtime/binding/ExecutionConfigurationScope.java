package io.pickleflow.runtime.binding;

import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.ConfigurationScope;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

/**
 * An {@link Execution} shown to a configurer without its {@link Execution#proceed() proceed()} control.
 *
 * @param execution the execution of the scope being configured
 */
record ExecutionConfigurationScope(Execution execution) implements ConfigurationScope {

    @Override
    public Node node() {
        return execution.node();
    }

    @Override
    public Lifetime lifetime() {
        return execution.lifetime();
    }

    @Override
    public @Nullable Resolver resolver() {
        return execution.resolver();
    }

    @Override
    public int attempt() {
        return execution.attempt();
    }

    @Override
    public @Nullable Status status() {
        return execution.status();
    }
}
