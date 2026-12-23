package io.github.pickleflow.it.micronaut;

import io.github.pickleflow.injection.micronaut.ScenarioScoped;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@ScenarioScoped
public class CartState implements AutoCloseable {

    static final AtomicInteger CREATED = new AtomicInteger();
    static final AtomicInteger DESTROYED = new AtomicInteger();
    static final Set<Integer> SEEN_INSTANCES = ConcurrentHashMap.newKeySet();

    private final int instanceNumber = CREATED.incrementAndGet();
    private int lastTotal;

    public int instanceNumber() {
        return instanceNumber;
    }

    public void setLastTotal(int lastTotal) {
        this.lastTotal = lastTotal;
    }

    public int lastTotal() {
        return lastTotal;
    }

    @Override
    public void close() {
        DESTROYED.incrementAndGet();
    }
}
