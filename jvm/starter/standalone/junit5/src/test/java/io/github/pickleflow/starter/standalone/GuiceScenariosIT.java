package io.github.pickleflow.starter.standalone;

import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.starter.standalone.scenarios.BasketSteps;
import io.github.pickleflow.starter.standalone.scenarios.OrderSteps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of {@link GuiceScenarios}: indexed with the module and run through {@link PickleFlowRuntime}, the
 * {@code @orders} scenarios run with the injector of {@link OrderSteps}, whose module takes the run's configuration,
 * {@code shop.stocked} of the module's {@code pickleflow.properties}, and the glue of each scenario shares a basket of
 * its own.
 */
public class GuiceScenariosIT {

    @AfterEach
    void cleanup() {
        GuiceScenariosConfigurer.clearCache();
    }

    @Test
    void scenariosRunWithTheInjectorOfTheGuiceScenariosClassAndGlueOfTheirOwn() {
        BasketSteps.SEEN.clear();
        Result result = PickleFlowRuntime.builder(GuiceScenariosIT.class.getClassLoader()).build().run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(BasketSteps.SEEN).hasSize(2).doesNotHaveDuplicates();
    }
}
