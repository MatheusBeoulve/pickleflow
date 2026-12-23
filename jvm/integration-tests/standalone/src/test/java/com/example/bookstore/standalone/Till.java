package com.example.bookstore.standalone;

import io.github.pickleflow.injection.guice.ScenarioScoped;

import java.util.ArrayList;
import java.util.List;

/** The till of one scenario: Guice makes one per scenario and closes it when the scenario ends. */
@ScenarioScoped
public class Till implements AutoCloseable {

    private final List<String> receipt = new ArrayList<>();
    private boolean open = true;

    void print(String line) {
        if (!open) {
            throw new IllegalStateException("the till is closed");
        }
        receipt.add(line);
    }

    List<String> receipt() {
        return List.copyOf(receipt);
    }

    @Override
    public void close() {
        open = false;
    }
}
