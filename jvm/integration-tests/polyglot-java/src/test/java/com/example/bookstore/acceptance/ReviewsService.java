package com.example.bookstore.acceptance;

import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Observer;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Status;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** A stand-in for the reviews service, up for the whole run, as a container would be. */
public class ReviewsService {

    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final AtomicInteger FAILED_SCENARIOS = new AtomicInteger();

    static boolean isRunning() {
        return RUNNING.get();
    }

    @Around(scope = "run")
    public static void runForTheWholeRun(Execution run) throws Throwable {
        RUNNING.set(true);
        try {
            run.proceed();
        } finally {
            RUNNING.set(false);
            System.out.println("Reviews service stopped; " + FAILED_SCENARIOS.get() + " scenarios failed.");
        }
    }

    /** Moderation features need the service: fail them at once when it is not there. */
    @Around(scope = "feature")
    @Where("@moderation")
    public void requireTheService(Execution feature) throws Throwable {
        if (!RUNNING.get()) {
            throw new IllegalStateException("the reviews service is not running");
        }
        feature.proceed();
    }

    @Observer
    public static void countFailures(Completed completed) {
        if (completed.node().descriptor().kind() == Descriptor.Kind.SCENARIO
                && completed.result().status() == Status.FAILED) {
            FAILED_SCENARIOS.incrementAndGet();
        }
    }
}
