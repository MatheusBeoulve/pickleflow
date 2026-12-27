package io.github.pickleflow.starter.cdi.injection;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** What a scenario's container keeps: every step class of the scenario shares it. */
@ApplicationScoped
public class Ledger {

    final List<String> entries = new CopyOnWriteArrayList<>();

    @Inject
    Event<OrderPlaced> placed;

    /**
     * @param item what is ordered
     */
    public void order(String item) {
        entries.add(item);
        placed.fire(new OrderPlaced(item));
    }
}
