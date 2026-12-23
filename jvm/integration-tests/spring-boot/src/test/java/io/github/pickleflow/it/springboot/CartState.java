package io.github.pickleflow.it.springboot;

import io.github.pickleflow.injection.spring.ScenarioScoped;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ScenarioScoped
public class CartState implements DisposableBean {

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
    public void destroy() {
        DESTROYED.incrementAndGet();
    }
}
