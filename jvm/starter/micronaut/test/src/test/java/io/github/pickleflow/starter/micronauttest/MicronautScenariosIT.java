package io.github.pickleflow.starter.micronauttest;

import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.starter.micronaut.test.MicronautScenarios;
import io.github.pickleflow.starter.micronaut.test.MicronautTestConfigurer;
import io.github.pickleflow.starter.micronauttest.scenarios.OrderSteps;
import io.github.pickleflow.starter.micronauttest.scenarios.StockSteps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of {@link MicronautScenarios}: indexed with the module and run through {@link PickleFlowRuntime},
 * the {@code @orders} scenarios run as tests of {@link OrderSteps}, whose mock reaches {@link StockSteps} and starts
 * over in each scenario.
 */
public class MicronautScenariosIT {

    @AfterEach
    void cleanup() {
        MicronautTestConfigurer.clearCache();
    }

    @Test
    void scenariosRunAsTestsOfTheMicronautScenariosClassSharingItsMockWithOtherGlue() {
        StockSteps.SEEN.clear();
        Result result = PickleFlowRuntime.builder(MicronautScenariosIT.class.getClassLoader()).build().run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(StockSteps.SEEN).containsExactlyInAnyOrder(1, 0);
    }
}
