package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.testing.TestLifetime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A container that logs what is registered, opened and closed, and gives each opened lifetime one instance of every
 * glue class, made with its no-argument constructor.
 */
final class TestObjectContainer implements ObjectContainer {

    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> failingScopes = ConcurrentHashMap.newKeySet();
    private final List<Class<?>> classes = new ArrayList<>();
    private boolean opened;

    /** What happened, as {@code glue X}, {@code open x}, {@code close x} and what tests add. */
    List<String> log() {
        synchronized (log) {
            return List.copyOf(log);
        }
    }

    void note(String line) {
        log.add(line);
    }

    /** Makes closing any lifetime of {@code scope} throw. */
    TestObjectContainer failClosing(String scope) {
        failingScopes.add(scope);
        return this;
    }

    @Override
    public void addClass(Class<?> glueClass) {
        if (opened) {
            throw new IllegalStateException("a lifetime was already opened");
        }
        log.add("glue " + glueClass.getSimpleName());
        classes.add(glueClass);
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Lifetime open(String scope) {
        opened = true;
        log.add("open " + scope);
        TestLifetime lifetime = TestLifetime.opened(scope, log, failingScopes);
        for (Class<?> glueClass : classes) {
            add(lifetime, glueClass);
        }
        return lifetime;
    }

    private static <T> void add(TestLifetime lifetime, Class<T> glueClass) {
        try {
            lifetime.addInstance(glueClass, glueClass.getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("cannot construct " + glueClass, e);
        }
    }
}
