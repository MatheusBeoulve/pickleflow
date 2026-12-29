package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * An {@link Execution} shown to a configurer without its {@link Execution#proceed() proceed()} control.
 */
public final class ExecutionConfigurationScope implements ConfigurationScope {

    private final Execution execution;
    private @Nullable Lifetime runsIn;
    private boolean finished;

    public ExecutionConfigurationScope(Execution execution) {
        this.execution = Objects.requireNonNull(execution, "execution");
    }

    @Override
    public Node node() {
        return execution.node();
    }

    @Override
    public Lifetime lifetime() {
        return runsIn != null ? runsIn : execution.lifetime();
    }

    @Override
    public @Nullable Status status() {
        return execution.status();
    }

    @Override
    public @Nullable Throwable failure() {
        return execution.failure();
    }

    @Override
    public void onRunEnd(AutoCloseable resource) {
        execution.onRunEnd(resource);
    }

    @Override
    @SuppressWarnings("resource") // ownership transfers to execution.lifetime().onClose
    public void runIn(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        if (finished) {
            throw new IllegalStateException("A scope's lifetime is given while its configurer configures it, not after");
        }
        if (runsIn != null) {
            throw new IllegalStateException("The scope " + execution.node().descriptor().name()
                    + " already runs in a lifetime its configurer gave: its context comes from one framework");
        }
        execution.lifetime().onClose(lifetime);
        runsIn = lifetime;
    }

    void finish() {
        finished = true;
    }

    @Nullable Lifetime runsIn() {
        return runsIn;
    }

    /**
     * @param configurer gives the configurer of a scope each time the scope runs
     * @return the middleware running it, then the scope
     */
    public static Middleware middleware(Supplier<Configurer> configurer) {
        return execution -> {
            ExecutionConfigurationScope scope = new ExecutionConfigurationScope(execution);
            try {
                configurer.get().configure(scope);
            } finally {
                scope.finish();
            }
            Lifetime runsIn = scope.runsIn();
            if (runsIn != null) {
                execution.proceed(runsIn);
            } else {
                execution.proceed();
            }
        };
    }
}
