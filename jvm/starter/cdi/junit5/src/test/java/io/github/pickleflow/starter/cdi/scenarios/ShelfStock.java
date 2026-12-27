package io.github.pickleflow.starter.cdi.scenarios;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The scenarios' stock: empty until a step stocks it, and living for the scenario. */
@ApplicationScoped
@Alternative
public class ShelfStock implements Stock {
    private final Map<String, Integer> levels = new ConcurrentHashMap<>();

    @Override
    public int available(String item) {
        return levels.getOrDefault(item, 0);
    }

    @Override
    public void stock(String item) {
        levels.put(item, 1);
    }
}
