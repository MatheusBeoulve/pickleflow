package io.github.pickleflow.starter.micronauttest;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.ConfiguredBy;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.runner.RunnerConfigurations;
import io.github.pickleflow.starter.micronaut.test.MicronautTestConfigurer;
import io.github.pickleflow.starter.micronauttest.specs.ShopTest;
import io.github.pickleflow.starter.micronauttest.specs.Till;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test proving a {@code @Meta} + {@code @ConfiguredBy} tag indexes with {@code PickleFlowIndexer} and runs
 * a feature's scenarios as tests of a {@code @MicronautTest} class through {@link PickleFlowRuntime}.
 */
public class MicronautTestConfiguredByIT {

    static final AtomicInteger RUNG = new AtomicInteger();

    @AfterEach
    void cleanup() {
        MicronautTestConfigurer.clearCache();
    }

    public static final class ShopTestConfigurer implements Configurer {
        public ShopTestConfigurer() {}

        @Override
        public void configure(ConfigurationScope scope) {
            MicronautTestConfigurer.of(ShopTest.class).configure(scope);
        }
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @ConfiguredBy(ShopTestConfigurer.class)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface WithShopTest {}

    public static final class TillSteps {
        private final Till till;
        private final Configuration configuration;

        public TillSteps(Till till, Configuration configuration) {
            this.till = till;
            this.configuration = configuration;
        }

        @Given("a till in the Micronaut test context")
        public void aTill() {
            assertThat(till.greeting()).isEqualTo("from-test");
            assertThat(configuration.get("app.runner", String.class)).contains("from-runner");
        }

        @Then("an apple rings up at the mocked price")
        public void ringsUp() {
            assertThat(till.ring("apple")).isEqualTo(7);
            RUNG.incrementAndGet();
        }
    }

    @Test
    void runsAFeatureAsTestsOfAMicronautTestClass() {
        RUNG.set(0);
        Result result = PickleFlowRuntime.builder(MicronautTestConfiguredByIT.class.getClassLoader())
                .configuration(RunnerConfigurations.ofMap(Map.of("app.runner", "from-runner")))
                .build()
                .run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(RUNG).hasValue(2);
    }
}
