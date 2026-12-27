package io.github.pickleflow.starter.cdi;

import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.starter.cdi.scenarios.OrderSteps;
import io.github.pickleflow.starter.cdi.scenarios.StockSteps;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of {@link CdiScenarios}: indexed with the module and run through {@link PickleFlowRuntime}, the
 * {@code @orders} scenarios each run in a container {@link OrderSteps} describes, its alternative stock selected and
 * shared with the other glue of the scenario, and starting over in the next.
 */
public class CdiScenariosIT {

    @Test
    void scenariosRunInContainersOfTheirOwnThatTheCdiScenariosClassDescribes() {
        StockSteps.SEEN.clear();
        Result result = PickleFlowRuntime.builder(CdiScenariosIT.class.getClassLoader()).build().run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(StockSteps.SEEN).hasSize(2);
    }
}
