package com.acme.shop.support;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Run-scoped diagnostic bean injected across hooks, observers, and parallel scenarios.
 */
public final class RunRecorder implements AutoCloseable {

    private final List<String> events = new CopyOnWriteArrayList<>();
    private final AtomicInteger closedSessions = new AtomicInteger();
    private final AtomicInteger flakyAttempts = new AtomicInteger();
    private final AtomicInteger activeWriters = new AtomicInteger();
    private final AtomicInteger maxActiveWriters = new AtomicInteger();
    private final AtomicInteger activeBrowsers = new AtomicInteger();
    private final AtomicInteger maxActiveBrowsers = new AtomicInteger();
    private volatile boolean runClosed;

    public void record(String event) {
        events.add(event);
    }

    public List<String> events() {
        return List.copyOf(events);
    }

    public int nextFlakyAttempt() {
        return flakyAttempts.incrementAndGet();
    }

    public void enterWriteSection() {
        int now = activeWriters.incrementAndGet();
        maxActiveWriters.accumulateAndGet(now, Math::max);
    }

    public void leaveWriteSection() {
        activeWriters.decrementAndGet();
    }

    public int maxActiveWriters() {
        return maxActiveWriters.get();
    }

    public void enterBrowserPool() {
        int now = activeBrowsers.incrementAndGet();
        maxActiveBrowsers.accumulateAndGet(now, Math::max);
    }

    public void leaveBrowserPool() {
        activeBrowsers.decrementAndGet();
    }

    public int maxActiveBrowsers() {
        return maxActiveBrowsers.get();
    }

    public void sessionClosed() {
        closedSessions.incrementAndGet();
    }

    public int closedSessions() {
        return closedSessions.get();
    }

    public boolean runClosed() {
        return runClosed;
    }

    @Override
    public void close() {
        runClosed = true;
    }
}
