package io.github.pickleflow.platform.tree;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * An {@link Execution} shown to a configurer without its {@link Execution#proceed() proceed()} control.
 */
final class ExecutionConfigurationScope implements ConfigurationScope {

    private final Execution execution;
    private @Nullable Lifetime replacement;
    private boolean finished;

    ExecutionConfigurationScope(Execution execution) {
        this.execution = Objects.requireNonNull(execution, "execution");
    }

    @Override
    public Node node() {
        return execution.node();
    }

    @Override
    public Lifetime lifetime() {
        return replacement != null ? replacement : execution.lifetime();
    }

    @Override
    public int attempt() {
        return execution.attempt();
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
    public void replaceLifetime(Lifetime replacement) {
        Objects.requireNonNull(replacement, "replacement");
        if (finished) {
            throw new IllegalStateException("Cannot replace lifetime after configure() has returned");
        }
        this.replacement = replacement;
    }

    void finish() {
        finished = true;
    }

    @Nullable Lifetime replacement() {
        return replacement;
    }
}
