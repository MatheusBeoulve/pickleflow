package io.pickleflow.starter.micronaut;

import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.indexer.api.ConfiguredBy;
import io.pickleflow.injection.micronaut.ScenarioScoped;
import io.pickleflow.platform.api.ConfigurationScope;
import io.pickleflow.platform.api.Configurer;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.runner.core.PickleFlowRuntime;
import io.pickleflow.runner.core.RunnerConfigurations;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test proving a real {@code @Meta} + {@code @ConfiguredBy} tag indexes with {@code PickleFlowIndexer}
 * and executes through {@link PickleFlowRuntime} using {@link MicronautContextConfigurer}.
 */
public class MicronautConfiguredByIT {

    @AfterEach
    void cleanup() {
        MicronautContextConfigurer.clearCache();
    }

    @Singleton
    @Requires(env = "meta-shop")
    static class ShopGreetingService {
        private final String greeting;

        ShopGreetingService(@Value("${shop.greeting:hello}") String greeting) {
            this.greeting = greeting;
        }

        String greeting() {
            return greeting;
        }
    }

    @ScenarioScoped
    @Requires(env = "meta-shop")
    static class ShopBag {
        private static final AtomicInteger SEQ = new AtomicInteger();
        static final Set<Integer> SEEN = ConcurrentHashMap.newKeySet();
        final int id = SEQ.incrementAndGet();
    }

    public static final class ShopMicronautConfigurer implements Configurer {
        public ShopMicronautConfigurer() {}

        @Override
        public void configure(ConfigurationScope scope) {
            MicronautContextConfigurer.builder()
                    .environments("meta-shop")
                    .property("shop.greeting", "ola-micronaut")
                    .build()
                    .configure(scope);
        }
    }

    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @ConfiguredBy(ShopMicronautConfigurer.class)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface WithShopMicronaut {}

    public static final class ShopMicronautSteps {
        private final ShopGreetingService greetingService;
        private final ShopBag bag;
        private final Configuration configuration;

        public ShopMicronautSteps(ShopGreetingService greetingService, ShopBag bag, Configuration configuration) {
            this.greetingService = greetingService;
            this.bag = bag;
            this.configuration = configuration;
        }

        @Given("a Micronaut context configured via meta tag")
        public void checkContext() {
            assertThat(greetingService.greeting()).isEqualTo("ola-micronaut");
            assertThat(configuration.get("shop.greeting", String.class)).contains("ola-micronaut");
            assertThat(configuration.get("app.runner", String.class)).contains("from-runner");
        }

        @Then("each scenario receives a fresh Micronaut scenario bag")
        public void checkFreshBag() {
            assertThat(ShopBag.SEEN.add(bag.id)).isTrue();
        }
    }

    @Test
    void runsFeatureWithMetaConfiguredByMicronautContextConfigurer() {
        ShopBag.SEEN.clear();
        Result result = PickleFlowRuntime.builder(MicronautConfiguredByIT.class.getClassLoader())
                .configuration(RunnerConfigurations.ofMap(Map.of("app.runner", "from-runner")))
                .build()
                .run();

        assertThat(result.status()).as("failure=%s", result.failure()).isEqualTo(Status.PASSED);
        assertThat(ShopBag.SEEN).hasSize(2);
    }
}
