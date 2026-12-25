package io.github.pickleflow.it.cucumberguice;

import java.util.concurrent.atomic.AtomicInteger;

/** One per injector; an injector serves one scenario at a time. */
public class Till {
    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicInteger closed = new AtomicInteger();

    public void open() {
        opened.incrementAndGet();
    }

    public void close() {
        closed.incrementAndGet();
    }

    public int running() {
        return opened.get() - closed.get();
    }
}
