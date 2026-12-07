package com.acme.shop.support;

import java.util.ArrayList;
import java.util.List;

/**
 * Scenario-scoped bean verifying isolated per-scenario state and deterministic teardown via {@link AutoCloseable}.
 */
public final class ShoppingSession implements AutoCloseable {

    private final RunRecorder recorder;
    private final List<String> items = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private String tenant = "";

    public ShoppingSession(RunRecorder recorder) {
        this.recorder = recorder;
    }

    public void setTenant(String tenant) {
        this.tenant = tenant;
    }

    public String tenant() {
        return tenant;
    }

    public void addItem(String item) {
        items.add(item);
    }

    public List<String> items() {
        return List.copyOf(items);
    }

    public void addNote(String note) {
        notes.add(note);
    }

    public List<String> notes() {
        return List.copyOf(notes);
    }

    @Override
    public void close() {
        recorder.sessionClosed();
    }
}
