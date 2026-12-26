package io.github.pickleflow.starter.micronauttest.scenarios;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The mock stock of a scenario: empty until a step stocks it. */
public final class StubStock implements Stock {
    private final Map<String, Integer> levels = new ConcurrentHashMap<>();

    void stock(String item) {
        levels.put(item, 1);
    }

    @Override
    public int available(String item) {
        return levels.getOrDefault(item, 0);
    }
}
