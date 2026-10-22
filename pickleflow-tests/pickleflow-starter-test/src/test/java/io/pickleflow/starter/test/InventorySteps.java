package io.pickleflow.starter.test;

import io.pickleflow.lang.en.Then;
import io.pickleflow.lang.en.When;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.processor.api.Glue;
import io.pickleflow.processor.api.Middleware;

import static org.assertj.core.api.Assertions.assertThat;

@Glue
public class InventorySteps {

    private final RunRecorder recorder;

    public InventorySteps(RunRecorder recorder) {
        this.recorder = recorder;
    }

    @ResourceLock
    @Middleware(scope = Middleware.Scope.SCENARIO, order = 0)
    void trackSerialLock(Context ctx, Invocation next) throws Throwable {
        int current = recorder.activeLockWorkers.incrementAndGet();
        recorder.maxConcurrentLocks.accumulateAndGet(current, Math::max);
        try {
            Thread.sleep(10);
            next.proceed(ctx);
        } finally {
            recorder.activeLockWorkers.decrementAndGet();
        }
    }

    @When("stock is reserved for {string}")
    void reserveStock(String sku) {
        assertThat(sku).startsWith("SKU-");
        recorder.reservedCount.incrementAndGet();
    }

    @Then("the reservation count is valid")
    void verifyReservationCount() {
        assertThat(recorder.reservedCount.get()).isGreaterThan(0);
    }
}
