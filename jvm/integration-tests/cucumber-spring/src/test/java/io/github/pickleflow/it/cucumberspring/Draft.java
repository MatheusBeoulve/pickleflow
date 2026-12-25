package io.github.pickleflow.it.cucumberspring;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What one scenario writes before pinning it: a @ScenarioScope bean, one per scenario. Glue holds a proxy of it, so
 * it is read through its methods.
 */
public class Draft {
    private static final AtomicInteger IDS = new AtomicInteger();
    static final Set<Integer> SEEN = ConcurrentHashMap.newKeySet();

    private final int id = IDS.incrementAndGet();
    private final List<String> lines = new ArrayList<>();

    public int id() {
        return id;
    }

    public void write(String line) {
        lines.add(line);
    }

    public List<String> lines() {
        return List.copyOf(lines);
    }
}
