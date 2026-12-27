package io.github.pickleflow.starter.micronauttest;

import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.starter.micronaut.test.MicronautScenarios;
import io.github.pickleflow.starter.micronaut.test.MicronautTestConfigurer;
import io.github.pickleflow.starter.micronauttest.scenarios.OrderSteps;
import io.github.pickleflow.starter.micronauttest.scenarios.StockSteps;
import io.micronaut.context.ApplicationContext;
import jakarta.inject.Inject;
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

    /** A standalone {@link MicronautScenarios} class using the meta-annotated {@code @MicronautTest} default. */
    @MicronautScenarios
    @Where("@default-micronaut-scenarios")
    public static class DefaultMicronautScenarios {
        @Inject
        ApplicationContext context;

        public DefaultMicronautScenarios() {}

        @Then("the default Micronaut context is injected")
        public void contextIsInjected() {
            assertThat(context).isNotNull();
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void micronautScenariosWorksWithoutExplicitMicronautTestAnnotation() {
        MicronautTestConfigurer configurer = MicronautTestConfigurer.of(DefaultMicronautScenarios.class);
        assertThat(configurer).isNotNull();
    }

    @Test
    void scenariosRunAsTestsOfTheMicronautScenariosClassSharingItsMockWithOtherGlue() {
        StockSteps.SEEN.clear();
        Result result = PickleFlowRuntime.builder(MicronautScenariosIT.class.getClassLoader()).build().run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(StockSteps.SEEN).containsExactlyInAnyOrder(1, 0);
    }
}
