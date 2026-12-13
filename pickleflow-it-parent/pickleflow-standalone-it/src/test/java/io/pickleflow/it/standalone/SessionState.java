package io.pickleflow.it.standalone;

import io.pickleflow.injection.guice.ScenarioScoped;

import java.util.concurrent.atomic.AtomicInteger;

@ScenarioScoped
public final class SessionState implements AutoCloseable {

    static final AtomicInteger CLOSED_COUNT = new AtomicInteger();

    private String environment = "";
    private String scenarioName = "";

    public void setEnvironment(String environment) {
        this.environment = environment;
    }

    public String environment() {
        return environment;
    }

    public void setScenarioName(String scenarioName) {
        this.scenarioName = scenarioName;
    }

    public String scenarioName() {
        return scenarioName;
    }

    @Override
    public void close() {
        CLOSED_COUNT.incrementAndGet();
    }
}
