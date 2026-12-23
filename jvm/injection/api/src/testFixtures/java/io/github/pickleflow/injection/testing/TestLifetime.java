package io.github.pickleflow.injection.testing;

import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A lifetime that logs what is opened and closed, finds instances in itself and then in the lifetimes enclosing it,
 * and fails to close the scopes it is told to.
 */
public final class TestLifetime implements Lifetime {

    private final String scope;
    private final @Nullable TestLifetime parent;
    private final List<String> log;
    private final Set<String> failingScopes;
    private final Map<Class<?>, Object> instances = new ConcurrentHashMap<>();
    private final List<AutoCloseable> owned = Collections.synchronizedList(new ArrayList<>());

    private TestLifetime(String scope, @Nullable TestLifetime parent, List<String> log, Set<String> failingScopes) {
        this.scope = scope;
        this.parent = parent;
        this.log = log;
        this.failingScopes = failingScopes;
    }

    /** The lifetime a run is given, of the scope {@code run}. */
    public static TestLifetime root() {
        return opened("run", Collections.synchronizedList(new ArrayList<>()), ConcurrentHashMap.newKeySet());
    }

    /** An outermost lifetime of {@code scope}, logging to {@code log} and failing to close {@code failingScopes}. */
    public static TestLifetime opened(String scope, List<String> log, Set<String> failingScopes) {
        return new TestLifetime(scope, null, log, failingScopes);
    }

    public String scope() {
        return scope;
    }

    /** What was opened and closed, as {@code open x} and {@code close x}. */
    public List<String> log() {
        synchronized (log) {
            return List.copyOf(log);
        }
    }

    /** Makes closing any lifetime of {@code failing} throw. */
    public TestLifetime failClosing(String failing) {
        failingScopes.add(failing);
        return this;
    }

    @Override
    public <T> T getInstance(Class<T> type) {
        Object instance = instances.get(type);
        if (instance != null) {
            return type.cast(instance);
        }
        if (parent != null) {
            return parent.getInstance(type);
        }
        throw new NoSuchElementException(type.getName());
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        instances.put(type, instance);
    }

    @Override
    public void onClose(AutoCloseable resource) {
        owned.add(resource);
    }

    @Override
    public <T> Optional<T> findInstance(Class<T> type) {
        try {
            return Optional.of(getInstance(type));
        } catch (NoSuchElementException e) {
            return Optional.empty();
        }
    }

    @Override
    public Lifetime open(String opened) {
        log.add("open " + opened);
        return new TestLifetime(opened, this, log, failingScopes);
    }

    @Override
    public void close() {
        log.add("close " + scope);
        List<AutoCloseable> closing;
        synchronized (owned) {
            closing = new ArrayList<>(owned);
            owned.clear();
        }
        Collections.reverse(closing);
        for (AutoCloseable resource : closing) {
            try {
                resource.close();
            } catch (Exception e) {
                throw new IllegalStateException("closing a resource of " + scope, e);
            }
        }
        if (failingScopes.contains(scope)) {
            throw new IllegalStateException("closing " + scope);
        }
    }
}
