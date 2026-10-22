package io.pickleflow.starter.test;

import io.pickleflow.processor.api.Glue;
import io.pickleflow.processor.api.OnEvent;
import io.pickleflow.processor.api.SpecificationEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

@Glue
public final class RunRecorder {

    final AtomicInteger workerStarts = new AtomicInteger();
    final AtomicInteger activeLockWorkers = new AtomicInteger();
    final AtomicInteger maxConcurrentLocks = new AtomicInteger();
    final AtomicInteger reservedCount = new AtomicInteger();
    final List<String> executedScenarios = new CopyOnWriteArrayList<>();

    @OnEvent(order = 0)
    void recordScenarioStart(SpecificationEvent.ScenarioStarted started) {
        executedScenarios.add(started.scenario().name());
    }
}
