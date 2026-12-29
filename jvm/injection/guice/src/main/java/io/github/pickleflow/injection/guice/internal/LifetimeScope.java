package io.github.pickleflow.injection.guice.internal;

import com.google.inject.Key;
import com.google.inject.Provider;
import com.google.inject.ProvisionException;
import com.google.inject.Scope;
import org.jspecify.annotations.Nullable;

import static io.github.pickleflow.injection.guice.internal.GuiceLifetime.currentLifetime;

/** Guice {@link Scope} backed by an active {@link GuiceLifetime} on the current thread. */
final class LifetimeScope implements Scope {

    private final @Nullable String targetScope;

    LifetimeScope(@Nullable String targetScope) {
        this.targetScope = targetScope;
    }

    @Override
    public <T> Provider<T> scope(Key<T> key, Provider<T> unscoped) {
        return () -> {
            @SuppressWarnings("resource") // borrowed from ACTIVE_LIFETIME, owned by caller
            GuiceLifetime active = currentLifetime();
            if (active == null) {
                throw new ProvisionException("No active PickleFlow lifetime for " + key);
            }
            GuiceLifetime target = active.resolveTarget(targetScope);
            return target.getOrCreate(key, unscoped);
        };
    }
}
